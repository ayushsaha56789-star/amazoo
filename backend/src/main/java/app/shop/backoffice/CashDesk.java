package app.shop.backoffice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import app.shop.backoffice.CashController.CashList;
import app.shop.backoffice.CashController.CashRow;
import app.shop.backoffice.CashController.CashSums;
import app.shop.backoffice.CashController.PaidRow;
import app.shop.backoffice.CashController.PaymentList;
import app.shop.backoffice.CashController.PaymentRow;
import app.shop.backoffice.CashController.PaymentText;
import app.shop.backoffice.CashController.Recorded;
import app.shop.backoffice.CashController.Settled;
import app.shop.orders.Cash;
import app.shop.orders.Cash.Parcel;
import app.shop.orders.Cash.Payment;
import app.shop.orders.Cash.Standing;
import app.shop.orders.Cash.Typed;
import app.shop.orders.Orders;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.staff.ActivityLog;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Matching the couriers' cash with the parcels. A payment written down goes to the log, and a difference closed goes to
 * the log of its order, with the reason.
 */
@Service
class CashDesk {

    static final int PAGE = 50;

    /** One line of the courier's list: the parcel's number (its tracking, or the order's), then its cash. */
    private static final Pattern LINE = Pattern.compile(
            "(?<parcel>[A-Za-z0-9-]{4,40})[\\s,;:|]+(?:₹|[Rr][Ss]\\.?|INR)?\\s*(?<amount>[0-9][0-9,]*(?:\\.[0-9]{1,2})?)(?:\\s*/-)?");
    private static final Pattern AMOUNT = Pattern.compile("[0-9]{1,10}(?:\\.[0-9]{1,2})?");
    private static final String NO_SUCH = "There is no such parcel with cash.";

    private final Cash cash;
    private final ActivityLog log;

    CashDesk(Cash cash, ActivityLog log) {
        this.cash = cash;
        this.log = log;
    }

    CashList list(String state, String words, int page) {
        var list = state(state);
        int at = Math.max(1, page);
        var found = cash.listed(list, words.strip().replaceAll("\\s+", " "), (at - 1) * PAGE, PAGE);
        var rows = found.parcels().stream().map(CashDesk::row).toList();
        return new CashList(sums(), rows, found.total(), at, pages(found.total()));
    }

    PaymentList payments(int page) {
        int at = Math.max(1, page);
        var found = cash.payments((at - 1) * PAGE, PAGE);
        var rows = found.payments().stream().map(CashDesk::row).toList();
        return new PaymentList(sums(), rows, found.total(), at, pages(found.total()));
    }

    @Transactional
    Recorded record(PaymentText text, long staff) {
        var courier = text.courier().strip().replaceAll("\\s+", " ");
        var reference = text.reference().replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        if (!reference.matches("[A-Z0-9]{6,35}")) {
            throw new Refused("reference", "A bank's reference (UTR) has 6 to 35 letters and digits, such as"
                    + " SBIN226123456789. Please copy it from the bank's statement.");
        }
        LocalDate paidOn;
        try {
            paidOn = LocalDate.parse(text.paidOn().strip());
        } catch (DateTimeParseException e) {
            throw new Refused("paidOn", "Please choose the day the money came into the bank.");
        }
        var amount = rupees(text.amount());
        if (amount == null || amount.signum() <= 0) {
            throw new Refused("amount", "Please write how much came into the bank in rupees, such as 12490 or"
                    + " 12,490.50.");
        }
        var lines = lines(text.parcels());
        var payment = cash.record(courier, reference, paidOn, amount, lines, staff);
        int parcels = payment.parcels().size();
        log.write("cash", payment.id(), "Wrote down " + Phrases.rupees(payment.amount()) + " from " + payment.courier()
                + ", paid on " + payment.day() + " with the reference " + payment.reference() + ", for " + parcels
                + (parcels == 1 ? " parcel." : " parcels."));
        long done = payment.parcels().stream().filter(p -> p.state() == Standing.DONE).count();
        long missing = parcels - done;
        var said = "Written down: " + Phrases.rupees(payment.amount()) + " for " + parcels
                + (parcels == 1 ? " parcel. " : " parcels. ")
                + (missing == 0 ? "The cash of " + (parcels == 1 ? "it" : "all of them") + " is settled."
                        : done + " " + (done == 1 ? "is" : "are") + " settled, and " + missing + " "
                                + (missing == 1 ? "is" : "are") + " on the Missing list: what came for "
                                + (missing == 1 ? "it" : "them") + " is not what was expected.");
        return new Recorded(row(payment), said);
    }

    @Transactional
    Settled close(String number, String reason, long staff) {
        var why = reason.strip().replaceAll("\\s+", " ");
        if (why.isEmpty()) {
            throw new Refused("reason", "Please write why.");
        }
        long n = Orders.number(number).orElseThrow(() -> new NotFound(NO_SUCH));
        var closed = cash.close(n, why, staff);
        var p = closed.parcel();
        var amount = Phrases.rupees(closed.amount().abs());
        String sentence;
        String said;
        if (closed.amount().signum() > 0) {
            sentence = "Closed " + amount + " of the cash of order " + p.shown() + " that the courier did not pay: "
                    + Phrases.brief(why);
            said = "Closed: " + amount + " of order " + p.shown() + " will not come from the courier.";
        } else {
            sentence = "Closed " + amount + " that the courier paid too much for order " + p.shown() + ": "
                    + Phrases.brief(why);
            said = "Closed: the " + amount + " paid too much for order " + p.shown() + " is settled.";
        }
        log.write("order", p.orderId(), sentence);
        return new Settled(row(p), said);
    }

    /**
     * The courier's list as typed or pasted from a spreadsheet: one parcel a line, empty lines left out. A line that is
     * not a parcel and its cash is refused with its place, a few at a time.
     */
    private static List<Typed> lines(String text) {
        var lines = new ArrayList<Typed>();
        var wrong = new ArrayList<String>();
        var all = text.split("\\R", -1);
        for (int i = 0; i < all.length; i++) {
            var line = all[i].strip();
            if (line.isEmpty()) {
                continue;
            }
            var m = LINE.matcher(line);
            @Nullable BigDecimal amount = m.matches() ? rupees(m.group("amount")) : null;
            if (amount == null) {
                wrong.add("Line " + (i + 1) + " is not a parcel and its cash.");
            } else if (amount.signum() <= 0) {
                wrong.add("Line " + (i + 1) + ": the cash of a parcel is more than ₹0.");
            } else {
                lines.add(new Typed(i + 1, m.group("parcel").toUpperCase(Locale.ROOT), amount));
            }
        }
        if (!wrong.isEmpty()) {
            var told = String.join(" ", wrong.subList(0, Math.min(5, wrong.size())));
            int more = wrong.size() - 5;
            throw new Refused("parcels", told + (more > 0 ? " And " + more + (more == 1 ? " more line" : " more lines")
                    + " like these." : "") + " Please write one parcel a line: its tracking or order number, then its"
                    + " cash, such as: SR1234567890 1249");
        }
        if (lines.isEmpty()) {
            throw new Refused("parcels", "Please write the parcels of the courier's list, one a line.");
        }
        if (lines.size() > Cash.MOST_PARCELS) {
            throw new Refused("parcels", "This list has " + lines.size() + " parcels, and at most " + Cash.MOST_PARCELS
                    + " can be written down at once. Please ask the courier for the list in parts.");
        }
        return lines;
    }

    /** "₹12,490.50", "Rs. 12490" or "12 490": rupees with at most 2 digits of paise, or null when it is not. */
    private static @Nullable BigDecimal rupees(String typed) {
        var plain = typed.strip().replaceFirst("^(?:₹|[Rr][Ss]\\.?|INR)", "").replaceFirst("/-$", "")
                .replaceAll("[,\\s]", "");
        return AMOUNT.matcher(plain).matches() ? new BigDecimal(plain) : null;
    }

    private CashSums sums() {
        var s = cash.sums();
        return new CashSums(Phrases.rupees(s.expected()), Phrases.rupees(s.received()), signed(s.closed()),
                Phrases.rupees(s.waiting()), Phrases.rupees(s.missing()),
                s.tooMuch().signum() > 0 ? Phrases.rupees(s.tooMuch()) : null, s.counts().get(Standing.WAITING),
                s.counts().get(Standing.MISSING), s.counts().get(Standing.DONE), s.payments());
    }

    private static CashRow row(Parcel p) {
        var open = p.open();
        return new CashRow(p.shown(), p.deliveredAt(), p.name(), p.city(), p.courier(), p.tracking(),
                Phrases.rupees(p.expected()), Phrases.rupees(p.received()), signed(p.closed()),
                Phrases.rupees(open.abs()), open.signum() < 0, p.state());
    }

    private static PaymentRow row(Payment p) {
        var parcels = p.parcels().stream().map(x -> new PaidRow(x.shown(), x.tracking(), Phrases.rupees(x.amount()),
                x.state(), Phrases.rupees(x.open().abs()), x.open().signum() < 0)).toList();
        return new PaymentRow(p.id(), p.courier(), p.reference(), p.paidOn(), p.day(), Phrases.rupees(p.amount()),
                p.madeBy(), p.madeAt(), parcels);
    }

    /** −₹50 for an amount below zero: the minus sign as people write it. */
    private static String signed(BigDecimal amount) {
        return amount.signum() < 0 ? "−" + Phrases.rupees(amount.abs()) : Phrases.rupees(amount);
    }

    private static int pages(int total) {
        return Math.max(1, (total + PAGE - 1) / PAGE);
    }

    private static Standing state(String state) {
        try {
            return Standing.valueOf(state.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Refused("state", "There is no such list.");
        }
    }
}

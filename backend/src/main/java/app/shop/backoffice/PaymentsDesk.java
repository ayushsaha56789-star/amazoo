package app.shop.backoffice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

import app.shop.backoffice.PaymentsController.MatchDifference;
import app.shop.backoffice.PaymentsController.MatchedDay;
import app.shop.backoffice.PaymentsController.PaymentsDone;
import app.shop.backoffice.PaymentsController.PaymentsView;
import app.shop.backoffice.PaymentsController.StuckRefund;
import app.shop.orders.Orders;
import app.shop.payments.DailyMatch;
import app.shop.payments.DailyMatch.Difference;
import app.shop.payments.DailyMatch.Matched;
import app.shop.payments.Payments;
import app.shop.payments.Payments.Stuck;
import app.shop.platform.Refused;
import app.shop.staff.ActivityLog;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The money paid online, for who looks after the money. A difference closed goes to the log of its order (or of the
 * difference, when it has no order) with the reason, and a refund sent again to the log of its order.
 */
@Service
class PaymentsDesk {

    /** How many days back the page shows the matched days. */
    static final int DAYS = 30;

    /** How many open differences, and refunds that need a person, the page shows at most. */
    static final int MOST = 200;

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE d MMMM uuuu", Locale.ENGLISH);

    private final Payments payments;
    private final DailyMatch match;
    private final ActivityLog log;

    PaymentsDesk(Payments payments, DailyMatch match, ActivityLog log) {
        this.payments = payments;
        this.match = match;
        this.log = log;
    }

    PaymentsView view() {
        var today = LocalDate.now(INDIA);
        var gateway = payments.gateway();
        // the days of the gateway in use: on a laptop that had the pretend one before, a day may be there twice
        var days = match.days(today.minusDays(DAYS), today).stream()
                .filter(day -> day.gateway().equals(gateway))
                .map(PaymentsDesk::row).toList();
        var open = match.open(MOST + 1);
        var differences = open.stream().limit(MOST).map(PaymentsDesk::row).toList();
        var refunds = payments.stuck(MOST).stream().map(PaymentsDesk::row).toList();
        return new PaymentsView(payments.on(), shown(gateway), days, differences, open.size() > MOST,
                refunds);
    }

    /** Matches a day with the gateway: outside a transaction, since the gateway may take a while to answer. */
    PaymentsDone match(String day) {
        LocalDate when;
        try {
            when = LocalDate.parse(day.strip());
        } catch (DateTimeParseException e) {
            throw new Refused("day", "Please choose a day.");
        }
        var done = match.match(when);
        var said = "Matched " + DAY.format(when) + ": " + count(done.payments(), "payment") + " of "
                + Phrases.rupees(done.paid()) + ", " + count(done.refunds(), "refund") + " of "
                + Phrases.rupees(done.refunded()) + ", and " + Phrases.rupees(done.settled()) + " paid into the bank. "
                + (done.open() == 0 ? "Nothing to look into." : count(done.open(), "difference") + " to look into.");
        return new PaymentsDone(view(), said);
    }

    @Transactional
    PaymentsDone close(long id, String reason, long staff) {
        var closed = match.close(id, reason, staff);
        var what = (closed.refund() ? "refund " : "payment ") + closed.what();
        var sentence = "Closed the difference of " + what + " in the match of " + DAY.format(closed.day()) + ": "
                + Phrases.brief(reason);
        var order = closed.orderId();
        if (order != null) {
            log.write("order", order, sentence);
        } else {
            log.write("payment", closed.id(), sentence);
        }
        return new PaymentsDone(view(), "Closed: the difference of " + what + ".");
    }

    @Transactional
    PaymentsDone again(long id, long staff) {
        var made = payments.again(id, staff);
        var amount = Phrases.rupees(made.amount());
        var order = Orders.shown(made.number());
        log.write("order", made.orderId(), "Sent again " + amount + " of order " + order
                + " that had failed to go back, with the number " + made.reference() + ".");
        return new PaymentsDone(view(),
                "Sent again: " + amount + " of order " + order + " goes back within a minute.");
    }

    private static MatchedDay row(Matched day) {
        return new MatchedDay(day.day(), DAY.format(day.day()), day.matchedAt(), day.payments(),
                Phrases.rupees(day.paid()), day.refunds(), Phrases.rupees(day.refunded()), Phrases.rupees(day.fees()),
                Phrases.rupees(day.settled()), day.open());
    }

    private static MatchDifference row(Difference d) {
        var number = d.number();
        return new MatchDifference(d.id(), d.day(), DAY.format(d.day()), d.what(), d.refund(), d.kind(), said(d),
                number == null ? null : Orders.shown(number), money(d.shop()), money(d.theirs()));
    }

    private static StuckRefund row(Stuck refund) {
        return new StuckRefund(refund.id(), Orders.shown(refund.number()), Phrases.rupees(refund.amount()),
                refund.reference(), refund.failed(), refund.trouble(), refund.madeAt());
    }

    /** What is wrong, in a sentence. */
    private static String said(Difference d) {
        var shop = Phrases.rupees(d.shop());
        var theirs = Phrases.rupees(d.theirs());
        if (d.refund()) {
            return switch (d.kind()) {
                case NOT_HERE -> "The gateway gave back " + theirs + ", and the shop has no such refund.";
                case NOT_THERE -> "The shop has a refund of " + shop + " that the gateway does not have.";
                case AMOUNT -> "The gateway gave back " + theirs + ", and the shop has " + shop + ".";
            };
        }
        return switch (d.kind()) {
            case NOT_HERE -> "The gateway took " + theirs + ", and the shop has no such payment.";
            case NOT_THERE -> "The shop has a payment of " + shop + " that the gateway does not have.";
            case AMOUNT -> "The gateway took " + theirs + ", and the shop has " + shop + ".";
        };
    }

    private static @Nullable String money(@Nullable BigDecimal amount) {
        return amount == null ? null : Phrases.rupees(amount);
    }

    private static String shown(String gateway) {
        return switch (gateway) {
            case "razorpay" -> "Razorpay";
            case "pretend" -> "The pretend gateway: no money moves";
            default -> "Not set up";
        };
    }

    private static String count(int n, String word) {
        return n + " " + (n == 1 ? word : word + "s");
    }
}

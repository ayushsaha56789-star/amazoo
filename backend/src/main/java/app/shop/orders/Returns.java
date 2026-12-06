package app.shop.orders;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

import app.shop.orders.Orders.Order;
import app.shop.orders.Orders.Status;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.stock.Stock;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Returns. Within the days the page of each product said when it was bought (7 for most, 0 for some), a shopper sends
 * back things that are unused and in their box, without writing to anyone: they choose the things, may say why, and say
 * where the money goes, a UPI ID or a bank account, before they confirm. Whatever its days, a thing that arrived
 * damaged, wrong, or different from its photos can come back within 7 days, as the law wants a shop to take such
 * things back. The shop has a courier collect the parcel, checks what comes back, puts it back on the
 * shelf and sends the money. One return for each order; one its shopper withdrew before the pickup does not count.
 *
 * <p>Each step is taken once: asked for again, it does nothing more. A step back or one skipped is refused. The shopper
 * gets a text at every step.
 *
 * <p>Where the money goes is kept whole only while the return is open. Texts, lists and the log only ever say "UPI ID
 * as***@okaxis" or "bank account ending 1234".
 *
 * <p>The money of an order paid online goes back by itself to how it was paid, so its shopper types nowhere where it
 * goes. When the things are back and fine, the payments send it through the gateway, in the same transaction, and the
 * return is refunded once the gateway says the money went: then it gets its credit note, and the shopper a text.
 */
@Service
public class Returns {

    /**
     * A thing that arrived damaged, wrong or different can be sent back until the end of the 7th day after delivery, a
     * day as it is in India, also when its own days are fewer.
     */
    public static final int DAYS = 7;

    /** How a thing of an order can be sent back today: for any reason, only as one that arrived not as it should, or no more. */
    public enum Back {
        ANY, FAULT, NO
    }

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final Pattern UPI = Pattern.compile("[a-z0-9][a-z0-9._-]{1,99}@[a-z][a-z0-9]{1,63}");
    private static final Pattern ACCOUNT = Pattern.compile("[0-9]{9,18}");
    private static final Pattern IFSC = Pattern.compile("[A-Z]{4}0[A-Z0-9]{6}");
    private static final Pattern REFERENCE = Pattern.compile("[A-Z0-9]{6,35}");
    private static final Logger log = LoggerFactory.getLogger(Returns.class);

    /** Said when who sends the money is to send that of an order paid online. */
    public static final String BACK_ONLINE = "This money goes back online by itself, to how the order was paid.";

    /** Where a return is. */
    public enum State {
        /** Asked for by the shopper, who got a text at once. */
        ASKED,
        /** A courier was asked to collect it. */
        COLLECTING,
        /** Back with the shop, checked and fine: back on the shelf, and its money is due. */
        RECEIVED,
        /** The money was sent. */
        REFUNDED,
        /** Not taken back, with a reason the shopper reads. */
        REFUSED,
        /** Stopped by the shopper before the pickup. */
        WITHDRAWN;

        /** Over: the money was sent, or the return ended without it. */
        public boolean closed() {
            return this == REFUNDED || this == REFUSED || this == WITHDRAWN;
        }

        String kept() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Why the things come back, as the shopper chose it: damaged, wrong thing, different from the photos, does not fit, changed my mind, other. */
    public enum Reason {
        DAMAGED, WRONG, DIFFERENT, FIT, MIND, OTHER;

        String kept() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Where the money goes: to a UPI ID or a bank account the shopper typed, or back to how an order paid online was paid. */
    public enum RefundTo {
        UPI, BANK, SOURCE;

        String kept() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * Where the money goes: a UPI ID, or a bank account with the IFSC of its branch and the name on it, or for an order
     * paid online back to how it was paid ({@link #AS_PAID}). Checked as it is made; "typed" makes one from what a
     * shopper typed, and says what to change. Written out, it is masked.
     */
    public record Payee(RefundTo to, @Nullable String upi, @Nullable String account, @Nullable String ifsc,
            @Nullable String holder) {

        /** Back to how the order was paid online: nothing to type, and nothing to keep. */
        public static final Payee AS_PAID = new Payee(RefundTo.SOURCE, null, null, null, null);

        public Payee {
            boolean ok = switch (to) {
                case UPI -> upi != null && UPI.matcher(upi).matches() && account == null && ifsc == null
                        && holder == null;
                case BANK -> upi == null && account != null && ACCOUNT.matcher(account).matches() && ifsc != null
                        && IFSC.matcher(ifsc).matches() && holder != null && !holder.isEmpty() && holder.length() <= 100;
                case SOURCE -> upi == null && account == null && ifsc == null && holder == null;
            };
            if (!ok) {
                throw new IllegalArgumentException("Where the money goes, as it is never kept");
            }
        }

        /**
         * What a shopper typed, tidied: spaces left out, and letters as UPI IDs and IFSCs write them. Back to how the
         * order was paid takes nothing typed.
         */
        public static Payee typed(RefundTo to, @Nullable String upi, @Nullable String account,
                @Nullable String accountAgain, @Nullable String ifsc, @Nullable String holder) {
            if (to == RefundTo.SOURCE) {
                return AS_PAID;
            }
            if (to == RefundTo.UPI) {
                var id = bare(upi).toLowerCase(Locale.ROOT);
                if (id.isEmpty()) {
                    throw new Refused("upi", "Please type your UPI ID, such as name@okaxis.");
                }
                if (!UPI.matcher(id).matches()) {
                    throw new Refused("upi", "This is not a UPI ID. It looks like name@okaxis: your UPI app shows it.");
                }
                return new Payee(to, id, null, null, null);
            }
            var number = bare(account);
            if (number.isEmpty()) {
                throw new Refused("account", "Please type the account number.");
            }
            if (!ACCOUNT.matcher(number).matches()) {
                throw new Refused("account", "An account number has 9 to 18 digits.");
            }
            if (!number.equals(bare(accountAgain))) {
                throw new Refused("accountAgain", "The two account numbers are not the same. Please type it again.");
            }
            var code = bare(ifsc).toUpperCase(Locale.ROOT);
            if (code.isEmpty()) {
                throw new Refused("ifsc", "Please type the IFSC of the branch.");
            }
            if (!IFSC.matcher(code).matches()) {
                throw new Refused("ifsc", "An IFSC has 11 letters and digits, such as SBIN0001234. The cheque book and"
                        + " the passbook show it.");
            }
            var name = holder == null ? "" : holder.strip().replaceAll("\\s+", " ");
            if (name.isEmpty()) {
                throw new Refused("holder", "Please type the name on the account.");
            }
            if (name.length() > 100) {
                throw new Refused("holder", "Please keep the name under 100 letters.");
            }
            return new Payee(to, null, number, code, name);
        }

        /** As texts, lists and the log say it: "UPI ID as***@okaxis", "bank account ending 1234", or "how it was paid". */
        public String masked() {
            if (to == RefundTo.SOURCE) {
                return "how it was paid";
            }
            if (to == RefundTo.UPI) {
                var id = Objects.requireNonNull(upi);
                var at = id.indexOf('@');
                return "UPI ID " + id.substring(0, at >= 6 ? 2 : 1) + "***" + id.substring(at);
            }
            var number = Objects.requireNonNull(account);
            return "bank account ending " + number.substring(number.length() - 4);
        }

        /** Never the whole of it, so that no log and no message can hold it by mistake. */
        @Override
        public String toString() {
            return masked();
        }

        private static String bare(@Nullable String typed) {
            return typed == null ? "" : typed.replaceAll("\\s+", "");
        }
    }

    /** One thing of the order, by its place in the order (the first is 0), and how many of it come back. */
    public record Item(int position, int quantity) {}

    /** What a shopper asks for. "reason" may be null and "words" empty: saying why is up to them. */
    public record Ask(List<Item> items, @Nullable Reason reason, String words, Payee payee) {}

    /** The courier who collects the parcel, their number for it, and the page where it can be followed. */
    public record Pickup(String courier, String tracking, @Nullable String link, Instant at) {}

    /**
     * The money sent: the bank's reference for it (UTR), who sent it, and when. Money that went back online has the
     * shop's own number of the refund, which the gateway keeps too, and was sent by nobody: it went when the gateway
     * said so.
     */
    public record Refund(String reference, @Nullable String by, Instant at) {}

    /**
     * A return. "amount" is what the things cost, and "delivery" the delivery charge when it comes back too; "sentTo"
     * says where the money goes, masked. "pickup" is there once a courier was asked to collect it, and "refund" once
     * the money was sent. "refusedBecause" is empty unless it was refused. "phone" and "from" are those of its order:
     * where the courier collects it.
     */
    public record Return(long id, long orderId, long number, String phone, Orders.Address from, State state,
            List<Item> items, @Nullable Reason reason,
            String words, BigDecimal amount, BigDecimal delivery, RefundTo refundTo, String sentTo,
            @Nullable Pickup pickup, String refusedBecause, Instant askedAt, @Nullable Instant receivedAt,
            @Nullable Instant closedAt, @Nullable Refund refund) {

        /** All the money that goes back. */
        public BigDecimal back() {
            return amount.add(delivery);
        }

        /** How many things come back. */
        public int things() {
            return items.stream().mapToInt(Item::quantity).sum();
        }

        /** The number of its order, as a shopper reads it out: 123-456-789. */
        public String shown() {
            return Orders.shown(number);
        }

        private Return with(List<Item> list) {
            return new Return(id, orderId, number, phone, from, state, list, reason, words, amount, delivery, refundTo,
                    sentTo, pickup,
                    refusedBecause, askedAt, receivedAt, closedAt, refund);
        }
    }

    /** What a step did: the return as it is now, its order, and whether it moved. A step taken already does nothing more. */
    public record Went(Return back, Order order, boolean moved) {}

    /** One page of a list of returns, and how many there are in all. */
    public record Found(List<Return> returns, int total) {}

    /**
     * The money of a return of an order paid online is due: the payments send it back to how the order was paid, or
     * refuse, and then nothing is taken back. Published inside the transaction that takes the return back.
     */
    public record MoneyDue(long number, long returnId, BigDecimal amount) {}

    private static final String READ = """
            select r.id, r.order_id, o.number, o.phone, o.name, o.house, o.area, o.city, o.state, o.pin, r.status, r.reason, r.words, r.amount, r.delivery, r.refund_to,
                   r.sent_to, r.pickup_courier, r.pickup_tracking, r.pickup_link, r.pickup_at, r.refuse_reason,
                   r.asked_at, r.received_at, r.closed_at, f.reference, s.name as made_by,
                   coalesce(f.sent_at, f.made_at) as made_at
            from return_request r
            join orders o on o.id = r.order_id
            -- the money that went: a return has one refund that did not fail at most. Money that goes back online
            -- went once the gateway says so, and one that failed may be sent again
            left join refund f on f.return_id = r.id and f.status = 'sent'
            left join staff s on s.id = f.made_by
            """;

    private final JdbcClient jdbc;
    private final Orders orders;
    private final Stock stock;
    private final OrderTexts texts;
    private final CreditNotes creditNotes;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    Returns(JdbcClient jdbc, Orders orders, Stock stock, OrderTexts texts, CreditNotes creditNotes,
            ApplicationEventPublisher events, Clock clock) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.stock = stock;
        this.texts = texts;
        this.creditNotes = creditNotes;
        this.events = events;
        this.clock = clock;
    }

    /** Whether the money of this order came online: then that of its return goes back the same way. */
    public static boolean paidOnline(Order order) {
        return order.pay() == Orders.Pay.ONLINE && order.paid();
    }

    /** The last day a return of this order can be asked for, for some of its things, or null when it was not delivered. */
    public @Nullable LocalDate lastDay(Order order) {
        var day = deliveredOn(order);
        return day == null ? null : day.plusDays(Math.max(DAYS,
                order.lines().stream().mapToInt(Orders.Line::returnDays).max().orElse(0)));
    }

    /**
     * The last day this thing of the order can be sent back for any reason, or null when it was not delivered, or when
     * it can only come back as one that arrived damaged, wrong or different.
     */
    public @Nullable LocalDate lastDay(Order order, Orders.Line line) {
        var day = deliveredOn(order);
        return day == null || line.returnDays() == 0 ? null : day.plusDays(line.returnDays());
    }

    /** Whether a return of this order can still be asked for, as far as the days go. */
    public boolean inTime(Order order) {
        var last = lastDay(order);
        return last != null && !today().isAfter(last);
    }

    /** How this thing of the order can be sent back today, as far as the days go. */
    public Back back(Order order, Orders.Line line) {
        var day = deliveredOn(order);
        if (day == null) {
            return Back.NO;
        }
        var own = lastDay(order, line);
        if (own != null && !today().isAfter(own)) {
            return Back.ANY;
        }
        return today().isAfter(day.plusDays(Math.max(DAYS, line.returnDays()))) ? Back.NO : Back.FAULT;
    }

    /** Whether things may come back for this reason also when their own days are over: they did not arrive as they should. */
    static boolean fault(@Nullable Reason reason) {
        return reason == Reason.DAMAGED || reason == Reason.WRONG || reason == Reason.DIFFERENT;
    }

    private @Nullable LocalDate deliveredOn(Order order) {
        var delivered = order.status() == Status.DELIVERED ? order.at(Status.DELIVERED) : null;
        return delivered == null ? null : delivered.atZone(INDIA).toLocalDate();
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(INDIA));
    }

    /** The returns that count of these orders, by order: those not withdrawn. Read in one go. */
    public Map<Long, Return> counting(Collection<Long> orderIds) {
        if (orderIds.isEmpty()) {
            return Map.of();
        }
        var found = complete(jdbc.sql(READ + " where r.order_id in (:ids) and r.status <> 'withdrawn'")
                .param("ids", orderIds)
                .query((rs, n) -> back(rs))
                .list());
        var byOrder = new HashMap<Long, Return>();
        found.forEach(r -> byOrder.put(r.orderId(), r));
        return byOrder;
    }

    /** Why an account cannot be deleted yet. */
    public static final String STILL_OPEN = "A return of yours is not over yet. You can delete your account once its"
            + " money is sent, or the return has ended.";

    /**
     * Whether a return of an account's orders, or of those its number confirmed as a guest, is not over yet: the
     * courier may still collect it, or its money is still due.
     */
    public boolean open(long customer, String phone) {
        return jdbc.sql("""
                select exists (
                  select 1 from return_request r join orders o on o.id = r.order_id
                  where r.closed_at is null
                    and (o.customer_id = :c or o.customer_id is null and o.phone = :p and o.hidden_at is null)
                )
                """)
                .param("c", customer)
                .param("p", phone)
                .query(Boolean.class)
                .single();
    }

    /**
     * The returns of these orders, now kept only for the law, keep what the law asks: the things, the money and where
     * it went, such as "UPI ID as***@okaxis" (the whole number went when the return ended). The words their shopper
     * wrote go. Refused while one of them is not over yet, such as one asked for at this very moment.
     */
    @Transactional
    public void forget(Collection<Long> orderIds) {
        if (orderIds.isEmpty()) {
            return;
        }
        var open = jdbc.sql("update return_request set words = '' where order_id in (:ids) returning closed_at is null")
                .param("ids", orderIds)
                .query(Boolean.class)
                .list();
        if (open.contains(true)) {
            throw new Refused("account", STILL_OPEN);
        }
    }

    /** The return of the order with this number: the one that counts, or else the last one its shopper withdrew. */
    public Optional<Return> ofNumber(long number) {
        return jdbc.sql(READ + """
                 where o.number = :n
                order by (r.status <> 'withdrawn') desc, r.asked_at desc, r.id desc
                limit 1
                """)
                .param("n", number)
                .query((rs, n) -> back(rs))
                .optional()
                .map(r -> complete(List.of(r)).getFirst());
    }

    /**
     * A shopper sends things back. Refused when the order is not delivered, the days of its things are over, it has a
     * return already, or the things are not in the order; and unless the money of an order paid online goes back to how
     * it was paid, and that of an order paid in cash to a UPI ID or bank account. The same return asked for again is the
     * same return. "words" come tidied.
     */
    @Transactional
    public Went ask(long number, Ask ask) {
        if (ask.words().length() > 300) {
            throw new IllegalArgumentException("Words as the shop website does not send them");
        }
        var order = locked(number);
        if (order.status() != Status.DELIVERED) {
            throw new Refused("step", switch (order.status()) {
                case CANCELLED -> "This order was cancelled.";
                case WAITING, LAPSED -> "This order is not confirmed.";
                case RETURNING, BACK -> "This order was not delivered: it came back to us, and there is nothing to pay.";
                default -> "Things can be sent back once the order is delivered.";
            });
        }
        if (paidOnline(order) != (ask.payee().to() == RefundTo.SOURCE)) {
            throw new Refused("refundTo", paidOnline(order)
                    ? "This order was paid online, so its money goes back to how it was paid."
                    : "Please choose where the money goes: a UPI ID or a bank account.");
        }
        var items = checked(order, ask.items());
        var now = latest(order);
        if (now.isPresent() && now.get().state() != State.WITHDRAWN) {
            var r = now.get();
            if (r.state() == State.ASKED && r.items().equals(items) && r.reason() == ask.reason()
                    && r.words().equals(ask.words()) && payeeOf(r.id()).filter(ask.payee()::equals).isPresent()) {
                return new Went(r, order, false);
            }
            throw new Refused("step", "This order has a return already.");
        }
        if (!inTime(order)) {
            throw new Refused("step", "The days to send things back ended on "
                    + OrderTexts.DAY.format(Objects.requireNonNull(lastDay(order))) + ".");
        }
        for (var i : items) {
            var line = order.lines().get(i.position());
            switch (back(order, line)) {
                case ANY -> { }
                case FAULT -> {
                    if (!fault(ask.reason())) {
                        var own = lastDay(order, line);
                        throw new Refused("reason", (own == null ? line.name() + " can only be sent back"
                                : "The " + line.returnDays() + " days to send back " + line.name() + " ended on "
                                        + OrderTexts.DAY.format(own) + ". It can still come back")
                                + " when it arrived damaged, wrong, or different from its photos: please say which.");
                    }
                }
                case NO -> throw new Refused("things", "The days to send back " + line.name() + " ended on "
                        + OrderTexts.DAY.format(Objects.requireNonNull(deliveredOn(order))
                                .plusDays(Math.max(DAYS, line.returnDays()))) + ".");
            }
        }
        var amount = BigDecimal.ZERO;
        for (var i : items) {
            var line = order.lines().get(i.position());
            amount = amount.add(line.price().multiply(BigDecimal.valueOf(i.quantity())));
        }
        var p = ask.payee();
        long id = jdbc.sql("""
                insert into return_request (order_id, reason, words, amount, refund_to, upi, account, ifsc, holder, sent_to)
                values (:order, :reason, :words, :amount, :to, :upi, :account, :ifsc, :holder, :sentTo)
                returning id
                """)
                .param("order", order.id())
                .param("reason", ask.reason() == null ? "" : ask.reason().kept())
                .param("words", ask.words())
                .param("amount", amount)
                .param("to", p.to().kept())
                .param("upi", p.upi())
                .param("account", p.account())
                .param("ifsc", p.ifsc())
                .param("holder", p.holder())
                .param("sentTo", p.masked())
                .query(Long.class)
                .single();
        for (var i : items) {
            jdbc.sql("insert into return_item (return_id, position, quantity) values (:id, :position, :quantity)")
                    .param("id", id).param("position", i.position()).param("quantity", i.quantity()).update();
        }
        var made = read(id);
        texts.returnAsked(order, made);
        return new Went(made, order, true);
    }

    /** The shopper stops their return, while no courier was asked to collect it yet. Stopped twice, it stays stopped. */
    @Transactional
    public Went withdraw(long number) {
        var order = locked(number);
        var r = latest(order).orElseThrow(() -> new NotFound("There is no return of order " + order.shown() + "."));
        if (r.state() == State.WITHDRAWN) {
            return new Went(r, order, false);
        }
        allowed(r, State.WITHDRAWN, State.ASKED);
        close(r, State.WITHDRAWN, "");
        texts.returnWithdrawn(order);
        return new Went(read(r.id()), order, true);
    }

    /**
     * A courier was asked to collect the parcel, and gave it a number of their own; the shopper gets it by text. One
     * number is one parcel. "courier", "tracking" and "link" come tidied.
     */
    @Transactional
    public Went pickup(long number, String courier, String tracking, @Nullable String link) {
        if (courier.isEmpty() || courier.length() > 60 || !tracking.matches("[A-Za-z0-9-]{4,40}")
                || link != null && !link.matches("https://\\S{1,292}")) {
            throw new IllegalArgumentException("A parcel as the admin website does not send it");
        }
        var order = locked(number);
        var r = open(order);
        if (r.state() == State.COLLECTING) {
            var p = Objects.requireNonNull(r.pickup(), "A return that is collected has its courier");
            if (p.courier().equals(courier) && p.tracking().equals(tracking) && Objects.equals(p.link(), link)) {
                return new Went(r, order, false);
            }
            throw new Refused("tracking", p.courier() + " collects it already, with the number " + p.tracking() + ".");
        }
        allowed(r, State.COLLECTING, State.ASKED);
        var other = jdbc.sql("""
                select o.number from return_request r join orders o on o.id = r.order_id
                where lower(r.pickup_courier) = lower(:courier) and upper(r.pickup_tracking) = upper(:tracking)
                """)
                .param("courier", courier)
                .param("tracking", tracking)
                .query(Long.class)
                .optional();
        if (other.isPresent()) {
            throw new Refused("tracking", "This number is already on the return of order " + Orders.shown(other.get())
                    + ".");
        }
        jdbc.sql("""
                update return_request
                set status = 'collecting', pickup_courier = :courier, pickup_tracking = :tracking, pickup_link = :link,
                    pickup_at = now()
                where id = :id
                """)
                .param("courier", courier).param("tracking", tracking).param("link", link).param("id", r.id())
                .update();
        var now = read(r.id());
        texts.pickup(order, now);
        return new Went(now, order, true);
    }

    /**
     * The parcel is back, and what is in it was checked and is fine: back on the shelf, so it can be bought again, and
     * its money is due. "deliveryBack" gives the delivery charge back too, when the mistake was the shop's. The money of
     * an order paid online goes back by itself, in the same transaction.
     */
    @Transactional
    public Went receive(long number, boolean deliveryBack) {
        var order = locked(number);
        var r = open(order);
        if (r.state() == State.RECEIVED) {
            return new Went(r, order, false);
        }
        allowed(r, State.RECEIVED, State.COLLECTING);
        jdbc.sql("update return_request set status = 'received', received_at = now(), delivery = :delivery where id = :id")
                .param("delivery", deliveryBack ? order.delivery() : BigDecimal.ZERO).param("id", r.id()).update();
        var things = new HashMap<Long, Integer>();
        r.items().forEach(i -> things.merge(order.lines().get(i.position()).variant(), i.quantity(), Integer::sum));
        stock.putBack(things);
        var now = read(r.id());
        if (now.refundTo() == RefundTo.SOURCE) {
            events.publishEvent(new MoneyDue(order.number(), now.id(), now.back()));
        }
        texts.returnReceived(order, now);
        return new Went(now, order, true);
    }

    /** Not taken back, before or after the pickup; the shopper reads why. "reason" comes tidied. */
    @Transactional
    public Went refuse(long number, String reason) {
        if (reason.isEmpty() || reason.length() > 300) {
            throw new IllegalArgumentException("A reason as the admin website does not send it");
        }
        var order = locked(number);
        var r = open(order);
        if (r.state() == State.REFUSED) {
            return new Went(r, order, false);
        }
        allowed(r, State.REFUSED, State.ASKED, State.COLLECTING);
        close(r, State.REFUSED, reason);
        texts.returnRefused(order, reason);
        return new Went(read(r.id()), order, true);
    }

    /**
     * Where the money of an open return goes, all of it, for who sends the money. Once the return is closed it is not
     * kept any more; that of an order paid online goes back by itself, and nobody sends it.
     */
    public Payee payee(long number) {
        var order = orders.withNumber(number)
                .orElseThrow(() -> new NotFound("There is no order " + Orders.shown(number) + "."));
        var r = open(order);
        if (r.refundTo() == RefundTo.SOURCE) {
            throw new Refused("step", BACK_ONLINE);
        }
        return payeeOf(r.id()).orElseThrow(() -> new Refused("step", "This return is closed, so where its money went is"
                + " not kept any more: it was the " + r.sentTo() + "."));
    }

    /**
     * The money was sent, with this reference of the bank (UTR); who sent it is "staff". From now on only the masked
     * account is kept. "reference" comes tidied: capitals, no spaces. The return gets its credit note in the same
     * transaction, when its order has an invoice. Refused for an order paid online: its money goes back by itself.
     */
    @Transactional
    public Went refund(long number, String reference, long staff) {
        if (!REFERENCE.matcher(reference).matches()) {
            throw new Refused("reference", "The bank's reference (UTR) has 6 to 35 letters and digits.");
        }
        var order = locked(number);
        var r = open(order);
        if (r.refundTo() == RefundTo.SOURCE) {
            throw new Refused("reference", BACK_ONLINE);
        }
        if (r.state() == State.REFUNDED) {
            var sent = Objects.requireNonNull(r.refund(), "A return whose money was sent has its refund");
            if (sent.reference().equals(reference)) {
                return new Went(r, order, false);
            }
            throw new Refused("reference", "The money for this return was sent already, with the reference "
                    + sent.reference() + ".");
        }
        allowed(r, State.REFUNDED, State.RECEIVED);
        var other = jdbc.sql("select o.number from refund f join orders o on o.id = f.order_id where f.reference = :ref")
                .param("ref", reference)
                .query(Long.class)
                .optional();
        if (other.isPresent()) {
            throw new Refused("reference", "This reference is on the refund of order " + Orders.shown(other.get())
                    + " already.");
        }
        jdbc.sql("""
                insert into refund (order_id, return_id, amount, method, sent_to, reference, made_by)
                values (:order, :return, :amount, :method, :sentTo, :reference, :staff)
                """)
                .param("order", order.id()).param("return", r.id()).param("amount", r.back())
                .param("method", r.refundTo().kept()).param("sentTo", r.sentTo()).param("reference", reference)
                .param("staff", staff)
                .update();
        close(r, State.REFUNDED, "");
        var now = read(r.id());
        // Whatever else closes a return as refunded, such as money given back online, makes its credit note too.
        creditNotes.issue(now, order);
        texts.refunded(order, now);
        return new Went(now, order, true);
    }

    /**
     * The money of a return of an order paid online went back, as the gateway says: the return is refunded, with its
     * credit note and a text, in the transaction that writes it down. Said again, it does nothing more.
     */
    @Transactional
    public void sentBack(long returnId) {
        long number = jdbc.sql("select o.number from return_request r join orders o on o.id = r.order_id where r.id = :id")
                .param("id", returnId)
                .query(Long.class)
                .single();
        var order = locked(number);
        var r = read(returnId);
        if (r.state() != State.RECEIVED) {
            if (r.state() != State.REFUNDED) {
                // no step comes after the money is due but this one: the money went all the same
                log.warn("Returns: money went back for the return of order {}, which is {}", order.shown(), r.state());
            }
            return;
        }
        close(r, State.REFUNDED, "");
        var now = read(r.id());
        creditNotes.issue(now, order);
        texts.refunded(order, now);
    }

    /**
     * One page of the returns at a step, or of all when "step" is null, that have the words in the number, phone, name
     * or town of their order. Those still to be done come oldest first, so that what waits longest is done first; the
     * others newest first.
     */
    public Found listed(@Nullable State step, String words, int offset, int limit) {
        var typed = words.strip().toLowerCase(Locale.ROOT);
        var digits = typed.replaceAll("[\\s+-]", "");
        var like = typed.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        var where = """
                where (cast(:step as text) is null or r.status = :step)
                  and (:typed = ''
                       or :digits ~ '^[0-9]{3,}$' and (cast(o.number as text) like :digits || '%'
                                                     or o.phone like '%' || :digits || '%')
                       or lower(o.name) like '%' || :like || '%' escape '\\'
                       or lower(o.city) like '%' || :like || '%' escape '\\')
                """;
        boolean todo = step != null && !step.closed();
        var kept = step == null ? null : step.kept();
        int total = jdbc.sql("select count(*) from return_request r join orders o on o.id = r.order_id " + where)
                .param("step", kept, java.sql.Types.VARCHAR)
                .param("typed", typed).param("digits", digits).param("like", like)
                .query(Integer.class).single();
        var page = complete(jdbc.sql(READ + where
                        + (todo ? " order by r.asked_at, r.id" : " order by r.asked_at desc, r.id desc")
                        + " offset :offset limit :limit")
                .param("step", kept, java.sql.Types.VARCHAR)
                .param("typed", typed).param("digits", digits).param("like", like)
                .param("offset", offset).param("limit", limit)
                .query((rs, n) -> back(rs))
                .list());
        return new Found(page, total);
    }

    /** How many returns are at each step now. */
    public Map<State, Integer> counts() {
        var counts = new EnumMap<State, Integer>(State.class);
        for (var s : State.values()) {
            counts.put(s, 0);
        }
        jdbc.sql("select status, count(*) as n from return_request group by status")
                .query(rs -> {
                    counts.put(state(rs.getString("status")), rs.getInt("n"));
                });
        return counts;
    }

    /** The order with this number, locked to the end of the transaction, so that two steps never cross. */
    private Order locked(long number) {
        jdbc.sql("select id from orders where number = :n for update")
                .param("n", number)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new NotFound("There is no order " + Orders.shown(number) + "."));
        return orders.withNumber(number).orElseThrow();
    }

    /** The return that counts, or else the last one withdrawn. */
    private Optional<Return> latest(Order order) {
        return ofNumber(order.number());
    }

    private Return open(Order order) {
        return latest(order).orElseThrow(() -> new NotFound("There is no return of order " + order.shown() + "."));
    }

    private Return read(long id) {
        return complete(List.of(jdbc.sql(READ + " where r.id = :id").param("id", id).query((rs, n) -> back(rs)).single()))
                .getFirst();
    }

    private Optional<Payee> payeeOf(long id) {
        return jdbc.sql("select refund_to, upi, account, ifsc, holder from return_request where id = :id and closed_at is null")
                .param("id", id)
                .query((rs, n) -> new Payee(RefundTo.valueOf(rs.getString("refund_to").toUpperCase(Locale.ROOT)),
                        rs.getString("upi"), rs.getString("account"), rs.getString("ifsc"), rs.getString("holder")))
                .optional();
    }

    /** Over, and where the money goes is forgotten, except as masked. */
    private void close(Return r, State to, String reason) {
        jdbc.sql("""
                update return_request
                set status = :status, refuse_reason = :reason, closed_at = now(),
                    upi = null, account = null, ifsc = null, holder = null
                where id = :id
                """)
                .param("status", to.kept()).param("reason", reason).param("id", r.id())
                .update();
    }

    /** Refused unless the return is at one of the steps "to" comes after. */
    private static void allowed(Return r, State to, State... from) {
        for (var f : from) {
            if (r.state() == f) {
                return;
            }
        }
        throw new Refused("step", switch (r.state()) {
            case ASKED -> to == State.RECEIVED ? "Please arrange the pickup first." : "It is not back with us yet.";
            case COLLECTING -> to == State.WITHDRAWN
                    ? "A courier is on the way to collect it, so the return cannot be stopped now."
                    : "It is not back with us yet.";
            case RECEIVED -> to == State.WITHDRAWN
                    ? "The things are back with us already, so the return cannot be stopped now."
                    : to == State.REFUSED ? "It was taken back already, so its money is due."
                    : "It is back with us already.";
            case REFUNDED -> "The money for this return was sent already.";
            case REFUSED -> "This return was refused.";
            case WITHDRAWN -> "The shopper stopped this return.";
        });
    }

    /** The things chosen, each at most as many as were bought, in the order of the order. */
    private static List<Item> checked(Order order, List<Item> items) {
        if (items.isEmpty()) {
            throw new Refused("things", "Please choose what you send back.");
        }
        var seen = new HashSet<Integer>();
        for (var i : items) {
            if (i.position() < 0 || i.position() >= order.lines().size() || !seen.add(i.position())
                    || i.quantity() < 1 || i.quantity() > order.lines().get(i.position()).quantity()) {
                throw new Refused("things", "Please choose again what you send back: this is not what the order has.");
            }
        }
        return items.stream().sorted(Comparator.comparingInt(Item::position)).toList();
    }

    private List<Return> complete(List<Return> heads) {
        if (heads.isEmpty()) {
            return heads;
        }
        var items = new HashMap<Long, List<Item>>();
        jdbc.sql("select return_id, position, quantity from return_item where return_id in (:ids) order by return_id, position")
                .param("ids", heads.stream().map(Return::id).toList())
                .query(rs -> {
                    items.computeIfAbsent(rs.getLong("return_id"), id -> new ArrayList<>())
                            .add(new Item(rs.getInt("position"), rs.getInt("quantity")));
                });
        return heads.stream().map(r -> r.with(List.copyOf(items.getOrDefault(r.id(), List.of())))).toList();
    }

    private static Return back(ResultSet rs) throws SQLException {
        var reason = rs.getString("reason");
        var courier = rs.getString("pickup_courier");
        var reference = rs.getString("reference");
        return new Return(rs.getLong("id"), rs.getLong("order_id"), rs.getLong("number"), rs.getString("phone"),
                new Orders.Address(rs.getString("name"), rs.getString("house"), rs.getString("area"),
                        rs.getString("city"), rs.getString("state"), rs.getString("pin")),
                state(rs.getString("status")),
                List.of(), reason.isEmpty() ? null : Reason.valueOf(reason.toUpperCase(Locale.ROOT)),
                rs.getString("words"), rs.getBigDecimal("amount"), rs.getBigDecimal("delivery"),
                RefundTo.valueOf(rs.getString("refund_to").toUpperCase(Locale.ROOT)), rs.getString("sent_to"),
                courier == null ? null : new Pickup(courier, rs.getString("pickup_tracking"), rs.getString("pickup_link"),
                        Objects.requireNonNull(instant(rs, "pickup_at"))),
                rs.getString("refuse_reason"), Objects.requireNonNull(instant(rs, "asked_at")), instant(rs, "received_at"),
                instant(rs, "closed_at"),
                reference == null ? null : new Refund(reference, rs.getString("made_by"),
                        Objects.requireNonNull(instant(rs, "made_at"))));
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }

    private static State state(String kept) {
        return State.valueOf(kept.toUpperCase(Locale.ROOT));
    }
}

package app.shop.orders;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.platform.Rupees;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The cash of the parcels. The courier collects it at the door and pays it into the shop's bank later, with a list of
 * the parcels it is for. Each parcel's cash is matched with that list: what was expected, what came, what a person
 * closed and what is still open. A parcel whose cash is late, or came short or too much, is "missing" until somebody
 * who looks after the money closes the difference, with the reason. So for every delivered parcel, and for all of them:
 * expected = received + closed + still open.
 */
@Service
public class Cash {

    /** Days after its delivery when the cash of a parcel counts as late. */
    public static final int LATE_DAYS = 10;
    /** At most so many parcels in one payment. */
    public static final int MOST_PARCELS = 2000;
    /** At most so many wrong lines are told at once; a list that is wrong all over says how many more. */
    private static final int TOLD = 5;
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.ENGLISH);

    /** Where the cash of a parcel stands. */
    public enum Standing {
        /** Nothing came yet, and it is not late. */
        WAITING,
        /** Late, short or too much: a person looks into it. */
        MISSING,
        /** All of it came, or a person closed the difference. */
        DONE
    }

    /** The cash of one delivered parcel: what was expected, what came for it, and what people closed. */
    public record Parcel(long orderId, long number, String name, String city, @Nullable String courier,
            @Nullable String tracking, Instant deliveredAt, BigDecimal expected, BigDecimal received, BigDecimal closed,
            Standing state) {

        public String shown() {
            return Orders.shown(number);
        }

        /** What is still to come: below zero when the courier paid too much. */
        public BigDecimal open() {
            return expected.subtract(received).subtract(closed);
        }
    }

    public record Listed(List<Parcel> parcels, int total) {}

    /** One line of the courier's list as it was typed: where it is in the list, the parcel's number and its cash. */
    public record Typed(int line, String parcel, BigDecimal amount) {}

    /** What one payment paid for one parcel, and where the cash of that parcel stands now. */
    public record Paid(long number, @Nullable String tracking, BigDecimal amount, Standing state, BigDecimal open) {

        public String shown() {
            return Orders.shown(number);
        }
    }

    /** A payment from a courier into the shop's bank, with the parcels it paid for. */
    public record Payment(long id, String courier, String reference, LocalDate paidOn, BigDecimal amount,
            @Nullable String madeBy, Instant madeAt, List<Paid> parcels) {

        /** 3 December 2026 */
        public String day() {
            return paidOn.format(DAY);
        }
    }

    public record Payments(List<Payment> payments, int total) {}

    /**
     * All the cash of the delivered parcels in its parts: what was expected is what came, what people closed, what
     * waits and what is missing, less what the courier paid too much. "counts" are the parcels of each list.
     */
    public record Sums(BigDecimal expected, BigDecimal received, BigDecimal closed, BigDecimal waiting,
            BigDecimal missing, BigDecimal tooMuch, Map<Standing, Integer> counts, int payments) {}

    /** Every delivered parcel paid in cash, what came for it, what was closed, and where it stands. */
    private static final String PARCELS = """
            with parcel as (
              select o.id, o.number, o.name, o.city, o.phone, s.courier, s.tracking, p.amount as expected,
                     coalesce((select sum(c.amount) from cash_collection c where c.order_id = o.id), 0) as received,
                     coalesce((select sum(x.amount) from cash_closing x where x.order_id = o.id), 0) as closed,
                     coalesce((select max(h.at) from order_status_history h
                               where h.order_id = o.id and h.status = 'delivered'), p.changed_at) as delivered_at
              from payment p
              join orders o on o.id = p.order_id
              left join shipment s on s.order_id = o.id
              where p.method = 'cash' and p.status = 'collected'
            ), parcels as (
              select *, expected - received - closed as open,
                     case when expected - received - closed = 0 then 'DONE'
                          when received = 0 and closed = 0 and delivered_at > :late then 'WAITING'
                          else 'MISSING' end as state
              from parcel
            )
            """;

    private final JdbcClient jdbc;
    private final Clock clock;

    Cash(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * One page of the parcels of a list that have the words in their order number, phone, parcel number or name.
     * Those still open come with the oldest delivery first, as the courier owes them longest; the done ones newest
     * first.
     */
    public Listed listed(Standing state, String words, int offset, int limit) {
        var typed = words.strip().toLowerCase(Locale.ROOT);
        var digits = typed.replaceAll("[\\s+-]", "");
        var like = typed.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        var where = """
                where state = :state
                  and (:typed = ''
                       or :digits ~ '^[0-9]{3,}$' and (cast(number as text) like :digits || '%'
                                                     or phone like '%' || :digits || '%')
                       or lower(coalesce(tracking, '')) like '%' || :like || '%' escape '\\'
                       or lower(name) like '%' || :like || '%' escape '\\')
                """;
        int total = jdbc.sql(PARCELS + "select count(*) from parcels " + where)
                .param("late", late()).param("state", state.name()).param("typed", typed).param("digits", digits)
                .param("like", like)
                .query(Integer.class).single();
        var rows = jdbc.sql(PARCELS + "select * from parcels " + where
                        + (state == Standing.DONE ? " order by delivered_at desc, id desc" : " order by delivered_at, id")
                        + " offset :offset limit :limit")
                .param("late", late()).param("state", state.name()).param("typed", typed).param("digits", digits)
                .param("like", like).param("offset", offset).param("limit", limit)
                .query((rs, n) -> parcel(rs))
                .list();
        return new Listed(rows, total);
    }

    /** The cash of the parcel of this order, when it was delivered and paid in cash. */
    public Optional<Parcel> ofNumber(long number) {
        return jdbc.sql(PARCELS + "select * from parcels where number = :number")
                .param("late", late()).param("number", number)
                .query((rs, n) -> parcel(rs))
                .optional();
    }

    /** All the cash of the delivered parcels, in its parts. */
    public Sums sums() {
        var counts = new EnumMap<Standing, Integer>(Standing.class);
        for (var s : Standing.values()) {
            counts.put(s, 0);
        }
        var sums = new HashMap<String, BigDecimal>();
        jdbc.sql(PARCELS + """
                select state, count(*) as n, sum(expected) as expected, sum(received) as received,
                       sum(closed) as closed, sum(greatest(open, 0)) as short, sum(greatest(-open, 0)) as over
                from parcels
                group by state
                """)
                .param("late", late())
                .query(rs -> {
                    var state = Standing.valueOf(rs.getString("state"));
                    counts.put(state, rs.getInt("n"));
                    for (var part : List.of("expected", "received", "closed")) {
                        sums.merge(part, rs.getBigDecimal(part), BigDecimal::add);
                    }
                    sums.merge(state == Standing.WAITING ? "waiting" : "missing", rs.getBigDecimal("short"),
                            BigDecimal::add);
                    sums.merge("over", rs.getBigDecimal("over"), BigDecimal::add);
                });
        int payments = jdbc.sql("select count(*) from courier_payment").query(Integer.class).single();
        return new Sums(sum(sums, "expected"), sum(sums, "received"), sum(sums, "closed"), sum(sums, "waiting"),
                sum(sums, "missing"), sum(sums, "over"), counts, payments);
    }

    /** One page of the payments from couriers, the latest first, each with its parcels. */
    public Payments payments(int offset, int limit) {
        int total = jdbc.sql("select count(*) from courier_payment").query(Integer.class).single();
        var ids = jdbc.sql("select id from courier_payment order by paid_on desc, id desc offset :offset limit :limit")
                .param("offset", offset).param("limit", limit)
                .query(Long.class).list();
        return new Payments(payments(ids), total);
    }

    /**
     * Writes down a payment from a courier: the day it came into the bank, the bank's reference for it, how much came,
     * and the courier's list, one parcel a line, by its order number or the courier's number for it. Each parcel must
     * be delivered and paid in cash, and once in the list; the parcels add up to what came. A list with mistakes is
     * refused with the lines that are wrong, and nothing is kept. "courier" and "reference" come tidied.
     */
    @Transactional
    public Payment record(String courier, String reference, LocalDate paidOn, BigDecimal amount, List<Typed> lines,
            long staff) {
        if (courier.isEmpty() || courier.length() > 60 || !reference.matches("[A-Z0-9]{6,35}") || amount.signum() <= 0
                || lines.isEmpty() || lines.size() > MOST_PARCELS
                || lines.stream().anyMatch(l -> l.amount().signum() <= 0 || l.amount().scale() > 2)) {
            throw new IllegalArgumentException("A payment as the admin website does not send it");
        }
        jdbc.sql("""
                select courier, paid_on, amount from courier_payment where reference = :reference
                """)
                .param("reference", reference)
                .query((rs, n) -> "This reference is written down already: " + Rupees.of(rs.getBigDecimal("amount"))
                        + " from " + rs.getString("courier") + ", paid on "
                        + rs.getObject("paid_on", LocalDate.class).format(DAY) + ".")
                .optional()
                .ifPresent(said -> {
                    throw new Refused("reference", said);
                });
        var today = LocalDate.now(clock.withZone(INDIA));
        if (paidOn.isAfter(today)) {
            throw new Refused("paidOn", "This day has not come yet. Please choose the day the money came into the bank.");
        }
        if (paidOn.isBefore(today.minusYears(1))) {
            throw new Refused("paidOn", "This day is more than a year ago. Please check the year.");
        }
        var wrong = new ArrayList<String>();
        var orders = new LinkedHashMap<Long, Typed>();
        var numbers = new HashMap<Long, Long>();
        for (var line : lines) {
            var found = find(line.parcel());
            var at = "Line " + line.line() + ": ";
            if (found.isEmpty()) {
                wrong.add(at + "no order or parcel has the number " + line.parcel() + ".");
                continue;
            }
            if (found.size() > 1) {
                wrong.add(at + line.parcel() + " is the number of more than one order. Please write the other number"
                        + " of this parcel.");
                continue;
            }
            var one = found.getFirst();
            var shown = Orders.shown(one.number());
            if (!one.cash()) {
                wrong.add(at + (one.underway() ? "order " + shown + " is not marked delivered yet. Please mark it"
                        + " delivered under Orders first." : "order " + shown + " has no cash to pay: it was not delivered."));
                continue;
            }
            var before = orders.putIfAbsent(one.id(), line);
            if (before != null) {
                wrong.add(at + "order " + shown + " is on line " + before.line() + " too.");
                continue;
            }
            numbers.put(one.id(), one.number());
        }
        if (!wrong.isEmpty()) {
            throw new Refused("parcels", told(wrong));
        }
        var sum = lines.stream().map(Typed::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (sum.compareTo(amount) != 0) {
            throw new Refused("amount", "The parcels add up to " + Rupees.of(sum) + ", and the bank received "
                    + Rupees.of(amount) + ". Please check both.");
        }
        // the cash of these parcels changes now: a person closing one of them at the same time waits for this
        jdbc.sql("select order_id from payment where order_id in (:ids) order by order_id for update")
                .param("ids", orders.keySet())
                .query(Long.class).list();
        long id = jdbc.sql("""
                insert into courier_payment (courier, reference, paid_on, amount, made_by)
                values (:courier, :reference, :paidOn, :amount, :staff)
                returning id
                """)
                .param("courier", courier).param("reference", reference).param("paidOn", paidOn)
                .param("amount", amount).param("staff", staff)
                .query(Long.class).single();
        orders.forEach((order, line) -> jdbc.sql("""
                insert into cash_collection (payment_id, order_id, amount) values (:payment, :order, :amount)
                """)
                .param("payment", id).param("order", order).param("amount", line.amount())
                .update());
        return payments(List.of(id)).getFirst();
    }

    /**
     * Closes what is still open on the cash of this order, with why: cash the courier will not pay, or paid in another
     * way, or paid too much. "reason" comes tidied. Says the parcel as it was just before, with what was closed.
     */
    @Transactional
    public Closed close(long number, String reason, long staff) {
        if (reason.isEmpty() || reason.length() > 300) {
            throw new IllegalArgumentException("A reason as the admin website does not send it");
        }
        var orderId = jdbc.sql("""
                select o.id from orders o join payment p on p.order_id = o.id
                where o.number = :number and p.method = 'cash' and p.status = 'collected'
                for update of p
                """)
                .param("number", number)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new NotFound("Order " + Orders.shown(number) + " has no cash from a courier."));
        var before = ofNumber(number).orElseThrow();
        var open = before.open();
        if (open.signum() == 0) {
            throw new Refused("reason", "Nothing is open on order " + before.shown() + ": all of its cash is settled.");
        }
        jdbc.sql("""
                insert into cash_closing (order_id, amount, reason, closed_by)
                values (:order, :amount, :reason, :staff)
                """)
                .param("order", orderId).param("amount", open).param("reason", reason).param("staff", staff)
                .update();
        return new Closed(ofNumber(number).orElseThrow(), open);
    }

    /** A parcel after a person closed its difference, and how much they closed: below zero when paid too much. */
    public record Closed(Parcel parcel, BigDecimal amount) {}

    /** An order that a number of the courier's list may mean: its own number, or its parcel's. */
    private record Found(long id, long number, String status, String paid, String method) {

        /** Delivered, and paid in cash at the door. */
        boolean cash() {
            return method.equals("cash") && paid.equals("collected");
        }

        /** On its way: it may be delivered and not yet marked so. */
        boolean underway() {
            return List.of("confirmed", "packed", "shipped", "out").contains(status);
        }
    }

    private List<Found> find(String parcel) {
        return jdbc.sql("""
                select o.id, o.number, o.status, p.status as paid, p.method
                from orders o join payment p on p.order_id = o.id
                where o.number = :number
                   or o.id in (select order_id from shipment where upper(tracking) = upper(:tracking))
                order by o.id
                """)
                .param("number", Orders.number(parcel).orElse(-1L))
                .param("tracking", parcel)
                .query((rs, n) -> new Found(rs.getLong("id"), rs.getLong("number"), rs.getString("status"),
                        rs.getString("paid"), rs.getString("method")))
                .list();
    }

    private List<Payment> payments(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        var parcels = new HashMap<Long, List<Paid>>();
        jdbc.sql(PARCELS + """
                select c.payment_id, x.number, x.tracking, c.amount, x.state, x.open
                from cash_collection c join parcels x on x.id = c.order_id
                where c.payment_id in (:ids)
                order by c.payment_id, x.number
                """)
                .param("late", late()).param("ids", ids)
                .query(rs -> {
                    parcels.computeIfAbsent(rs.getLong("payment_id"), k -> new ArrayList<>())
                            .add(new Paid(rs.getLong("number"), rs.getString("tracking"), rs.getBigDecimal("amount"),
                                    Standing.valueOf(rs.getString("state")), rs.getBigDecimal("open")));
                });
        return jdbc.sql("""
                select p.id, p.courier, p.reference, p.paid_on, p.amount, s.name as made_by, p.made_at
                from courier_payment p left join staff s on s.id = p.made_by
                where p.id in (:ids)
                order by p.paid_on desc, p.id desc
                """)
                .param("ids", ids)
                .query((rs, n) -> new Payment(rs.getLong("id"), rs.getString("courier"), rs.getString("reference"),
                        rs.getObject("paid_on", LocalDate.class), rs.getBigDecimal("amount"), rs.getString("made_by"),
                        rs.getTimestamp("made_at").toInstant(), parcels.getOrDefault(rs.getLong("id"), List.of())))
                .list();
    }

    /** Cash of a parcel delivered before this is late. */
    private Timestamp late() {
        return Timestamp.from(clock.instant().minus(Duration.ofDays(LATE_DAYS)));
    }

    private static Parcel parcel(ResultSet rs) throws SQLException {
        return new Parcel(rs.getLong("id"), rs.getLong("number"), rs.getString("name"), rs.getString("city"),
                rs.getString("courier"), rs.getString("tracking"), rs.getTimestamp("delivered_at").toInstant(),
                rs.getBigDecimal("expected"), rs.getBigDecimal("received"), rs.getBigDecimal("closed"),
                Standing.valueOf(rs.getString("state")));
    }

    private static BigDecimal sum(Map<String, BigDecimal> sums, String part) {
        return sums.getOrDefault(part, BigDecimal.ZERO);
    }

    private static String told(List<String> wrong) {
        var said = String.join(" ", wrong.subList(0, Math.min(TOLD, wrong.size())));
        int more = wrong.size() - TOLD;
        return more <= 0 ? said : said + " And " + more + (more == 1 ? " more line" : " more lines") + " like these.";
    }
}

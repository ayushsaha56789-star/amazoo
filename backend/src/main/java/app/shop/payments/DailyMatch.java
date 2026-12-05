package app.shop.payments;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.annotation.PreDestroy;

import app.shop.platform.NotFound;
import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The daily match with the gateway: what it took, gave back and paid into the bank on a day of India's time, next to
 * what the shop has. Every payment and refund is matched by the gateway's number of it. One the gateway has and the
 * shop not, one the shop has and the gateway not, and one of another amount is a difference, which stays open until a
 * person closes it, with the reason. Every morning for the day before, and for a day of the week before that was not
 * matched yet; and again whenever a person asks. A day matched again closes its differences that are gone, and opens
 * again those it closed so that are back; one a person closed stays closed.
 */
@Service
public class DailyMatch {

    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    /** What closes a difference that is gone when its day is matched again. */
    public static final String GONE = "Matched when the day was matched again.";

    public static final String NOT_OVER = "A day can be matched once it is over.";
    public static final String TOO_OLD = "Days of more than a year ago are not matched again.";
    public static final String OFF = "Paying online is not set up.";
    public static final String NO_SUCH = "There is no such difference.";
    public static final String CLOSED = "This difference is closed already.";

    /** How far round a day the gateway's lists are read: a refund may reach it a little after the shop made it. */
    private static final Duration MARGIN = Duration.ofHours(1);

    /** How many days back the morning's match looks for a day that was not matched. */
    private static final int WEEK = 7;

    /** How many numbers are looked up in the tables at once. */
    private static final int AT_ONCE = 1000;

    private static final Logger log = LoggerFactory.getLogger(DailyMatch.class);

    /** A matched day: the gateway's counts and sums, and how many of its differences are open. */
    public record Matched(LocalDate day, String gateway, Instant matchedAt, int payments, BigDecimal paid, int refunds,
            BigDecimal refunded, BigDecimal fees, BigDecimal settled, int open) {}

    /** What a difference is. */
    public enum Mismatch {
        /** The gateway has the payment or refund, and the shop not. */
        NOT_HERE,
        /** The shop has it, and the gateway not. */
        NOT_THERE,
        /** Both have it, of another amount. */
        AMOUNT
    }

    /**
     * A difference of the match, of the payment or refund with the gateway's number "what": a refund when "refund".
     * "shop" is its amount at the shop, "theirs" at the gateway; the order, when it is known.
     */
    public record Difference(long id, LocalDate day, String gateway, String what, boolean refund, Mismatch kind,
            @Nullable Long orderId, @Nullable Long number, @Nullable BigDecimal shop, @Nullable BigDecimal theirs,
            Instant foundAt) {}

    /** A payment or a refund as the shop has it: the gateway's number of it, its amount and its order. */
    private record Ours(String what, BigDecimal amount, long order, @Nullable String payment,
            @Nullable String reference) {}

    /** A difference as found. */
    private record Found(String what, String kind, @Nullable Long order, @Nullable BigDecimal shop,
            @Nullable BigDecimal theirs) {}

    private final Gateway gateway;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final AtomicBoolean busy = new AtomicBoolean();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("payments-match").daemon().factory());

    DailyMatch(Gateway gateway, JdbcClient jdbc, PlatformTransactionManager transactions) {
        this.gateway = gateway;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactions);
    }

    /**
     * Every morning, once the gateway's day is over in its lists too: the day before, and any day of the week before
     * that was not matched, such as when the server was off. On a thread of its own, since the gateway may take a while.
     * Not with the pretend gateway, which forgets its lists whenever the server stops: there a person matches a day
     * with the button.
     */
    @Scheduled(cron = "${shop.payments.match-cron:0 30 6 * * *}", zone = "Asia/Kolkata")
    void everyMorning() {
        if (!gateway.on() || "pretend".equals(gateway.name()) || !busy.compareAndSet(false, true)) {
            return;
        }
        try {
            worker.execute(() -> {
                try {
                    morning(LocalDate.now(INDIA));
                } finally {
                    busy.set(false);
                }
            });
        } catch (RejectedExecutionException e) {
            // the server stops
            busy.set(false);
        }
    }

    /** The morning's match: the day before "today", and the days of the week before it that were not matched yet. */
    void morning(LocalDate today) {
        var yesterday = today.minusDays(1);
        var days = new ArrayList<LocalDate>();
        var matched = new HashSet<>(jdbc.sql("""
                select day from pay_day where gateway = :gateway and day between :first and :last
                """)
                .param("gateway", gateway.name())
                .param("first", yesterday.minusDays(WEEK))
                .param("last", yesterday)
                .query(LocalDate.class).list());
        for (var day = yesterday.minusDays(WEEK); day.isBefore(yesterday); day = day.plusDays(1)) {
            if (!matched.contains(day)) {
                days.add(day);
            }
        }
        days.add(yesterday);
        for (var day : days) {
            try {
                var done = match(day, today);
                if (done.open() > 0) {
                    log.warn("Payments: the match of {} with {} has {} open differences: a person looks into them",
                            day, done.gateway(), done.open());
                }
            } catch (Refused e) {
                // the gateway could not be asked: the next morning matches this day too, as one not matched yet
                log.warn("Payments: {} could not be matched: {}", day, e.getMessage());
            } catch (RuntimeException e) {
                log.error("Payments: {} could not be matched", day, e);
            }
        }
    }

    /** Matches a day that is over with the gateway. */
    public Matched match(LocalDate day) {
        return match(day, LocalDate.now(INDIA));
    }

    /** Matches a day as if it were "today" now: the tests match today as if it were over. */
    Matched match(LocalDate day, LocalDate today) {
        outside();
        if (!gateway.on()) {
            throw new Refused("day", OFF);
        }
        if (!day.isBefore(today)) {
            throw new Refused("day", NOT_OVER);
        }
        if (day.isBefore(today.minusYears(1))) {
            throw new Refused("day", TOO_OLD);
        }
        var from = day.atStartOfDay(INDIA).toInstant();
        var to = day.plusDays(1).atStartOfDay(INDIA).toInstant();
        Gateway.Day theirs;
        try {
            theirs = gateway.day(from.minus(MARGIN), to.plus(MARGIN));
        } catch (Gateway.Trouble e) {
            throw new Refused("day", "The gateway could not be asked just now. " + e.getMessage());
        }
        var found = new ArrayList<Found>();

        // what the gateway took that day, and what the shop has as taken that day
        var taken = theirs.payments().stream().filter(p -> within(p.at(), from, to)).toList();
        var known = ours("""
                select payment as what, amount, order_id, payment, null as reference
                  from pay_in
                 where gateway = :gateway and payment in (:ids)
                """, taken.stream().map(Gateway.Taken::payment).toList());
        for (var payment : taken) {
            var mine = known.get(payment.payment());
            if (mine == null) {
                found.add(new Found(payment.payment(), "not_here", null, null, payment.amount()));
            } else if (mine.amount().compareTo(payment.amount()) != 0) {
                found.add(new Found(payment.payment(), "amount", mine.order(), mine.amount(), payment.amount()));
            }
        }
        var theirPayments = new HashSet<String>();
        theirs.payments().forEach(p -> theirPayments.add(p.payment()));
        for (var mine : jdbc.sql("""
                select payment as what, amount, order_id, payment, null as reference
                  from pay_in
                 where gateway = :gateway and paid_at >= :from and paid_at < :to
                """)
                .param("gateway", gateway.name())
                .param("from", at(from))
                .param("to", at(to))
                .query(DailyMatch::ours).list()) {
            if (!theirPayments.contains(mine.what())) {
                found.add(new Found(mine.what(), "not_there", mine.order(), mine.amount(), null));
            }
        }

        // what the gateway gave back that day, and what the shop sent back that day; a refund that failed is not one
        var given = theirs.refunds().stream().filter(r -> within(r.at(), from, to)).toList();
        var sent = ours("""
                select r.gateway_refund as what, r.amount, r.order_id, i.payment, r.reference
                  from refund r join pay_in i on i.id = r.pay_in_id
                 where i.gateway = :gateway and r.status <> 'failed' and r.gateway_refund in (:ids)
                """, given.stream().map(Gateway.Gave::refund).toList());
        for (var refund : given) {
            var mine = sent.get(refund.refund());
            if (mine == null) {
                found.add(new Found(refund.refund(), "not_here", orderOf(refund.payment()), null, refund.amount()));
            } else if (mine.amount().compareTo(refund.amount()) != 0) {
                found.add(new Found(refund.refund(), "amount", mine.order(), mine.amount(), refund.amount()));
            }
        }
        var theirRefunds = new HashSet<String>();
        theirs.refunds().forEach(r -> theirRefunds.add(r.refund()));
        for (var mine : jdbc.sql("""
                select r.gateway_refund as what, r.amount, r.order_id, i.payment, r.reference
                  from refund r join pay_in i on i.id = r.pay_in_id
                 where i.gateway = :gateway and r.status <> 'failed' and r.gateway_refund is not null
                   and r.made_at >= :from and r.made_at < :to
                """)
                .param("gateway", gateway.name())
                .param("from", at(from))
                .param("to", at(to))
                .query(DailyMatch::ours).list()) {
            if (!theirRefunds.contains(mine.what()) && !stillThere(mine)) {
                found.add(new Found(mine.what(), "not_there", mine.order(), mine.amount(), null));
            }
        }

        var settled = theirs.settlements().stream().filter(s -> within(s.at(), from, to)).toList();
        return Objects.requireNonNull(tx.execute(status -> {
            // one match of a day at a time, also on several servers
            jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:key, 0))")
                    .param("key", "pay_day " + gateway.name() + " " + day)
                    .query((rs, n) -> n)
                    .single();
            // all of the day's open differences are closed, and those found again opened again at once
            jdbc.sql("""
                    update pay_difference set closed_at = now(), reason = :gone
                     where day = :day and gateway = :gateway and closed_at is null
                    """)
                    .param("gone", GONE)
                    .param("day", day)
                    .param("gateway", gateway.name())
                    .update();
            for (var difference : found) {
                jdbc.sql("""
                        insert into pay_difference (day, gateway, what, kind, order_id, shop, theirs)
                        values (:day, :gateway, :what, :kind, :order, :shop, :theirs)
                        on conflict (gateway, what, kind) do update
                           set day = excluded.day, order_id = excluded.order_id, shop = excluded.shop,
                               theirs = excluded.theirs, closed_at = null, reason = null
                         where pay_difference.closed_by is null
                        """)
                        .param("day", day)
                        .param("gateway", gateway.name())
                        .param("what", difference.what())
                        .param("kind", difference.kind())
                        .param("order", difference.order())
                        .param("shop", difference.shop())
                        .param("theirs", difference.theirs())
                        .update();
            }
            return jdbc.sql("""
                    insert into pay_day (day, gateway, matched_at, payments, paid, refunds, refunded, fees, settled, open)
                    values (:day, :gateway, now(), :payments, :paid, :refunds, :refunded, :fees, :settled,
                            (select count(*) from pay_difference
                              where day = :day and gateway = :gateway and closed_at is null))
                    on conflict (day, gateway) do update
                       set matched_at = excluded.matched_at, payments = excluded.payments, paid = excluded.paid,
                           refunds = excluded.refunds, refunded = excluded.refunded, fees = excluded.fees,
                           settled = excluded.settled, open = excluded.open
                    returning day, gateway, matched_at, payments, paid, refunds, refunded, fees, settled, open
                    """)
                    .param("day", day)
                    .param("gateway", gateway.name())
                    .param("payments", taken.size())
                    .param("paid", sum(taken.stream().map(Gateway.Taken::amount).toList()))
                    .param("refunds", given.size())
                    .param("refunded", sum(given.stream().map(Gateway.Gave::amount).toList()))
                    .param("fees", sum(settled.stream().map(Gateway.Settled::fees).toList()))
                    .param("settled", sum(settled.stream().map(Gateway.Settled::amount).toList()))
                    .query(DailyMatch::matched)
                    .single();
        }));
    }

    /** The days matched from "first" to "last", the latest first, each with the differences still open now. */
    public List<Matched> days(LocalDate first, LocalDate last) {
        return jdbc.sql("""
                select p.day, p.gateway, p.matched_at, p.payments, p.paid, p.refunds, p.refunded, p.fees, p.settled,
                       (select count(*) from pay_difference d
                         where d.day = p.day and d.gateway = p.gateway and d.closed_at is null)::int as open
                  from pay_day p
                 where p.day between :first and :last
                 order by p.day desc, p.gateway
                """)
                .param("first", first)
                .param("last", last)
                .query(DailyMatch::matched).list();
    }

    /** The differences that are open, the oldest day first: at most "most". */
    public List<Difference> open(int most) {
        return jdbc.sql(DIFFERENCES + """
                 where d.closed_at is null
                 order by d.day, d.id
                 limit :most
                """)
                .param("most", most)
                .query(DailyMatch::difference).list();
    }

    /** How many differences are open. */
    public int openCount() {
        return jdbc.sql("select count(*) from pay_difference where closed_at is null").query(Integer.class).single();
    }

    /**
     * Closes a difference that is open, with the reason, kept for the accountant: such as a payment that was taken by
     * hand on the gateway's own website. It stays closed when its day is matched again. Joins the caller's transaction.
     */
    public Difference close(long id, String reason, long staff) {
        var why = reason.strip().replaceAll("\\s+", " ");
        if (why.isEmpty()) {
            throw new Refused("reason", "Please write why.");
        }
        int closed = jdbc.sql("""
                update pay_difference set closed_by = :staff, closed_at = now(), reason = :reason
                 where id = :id and closed_at is null
                """)
                .param("staff", staff)
                .param("reason", why)
                .param("id", id)
                .update();
        var difference = jdbc.sql(DIFFERENCES + " where d.id = :id").param("id", id)
                .query(DailyMatch::difference).optional().orElseThrow(() -> new NotFound(NO_SUCH));
        if (closed == 0) {
            throw new Refused("reason", CLOSED);
        }
        return difference;
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    /**
     * Whether the gateway still has a refund that was not in its list of the day, such as one the shop made just before
     * midnight that reached the gateway only the day after.
     */
    private boolean stillThere(Ours refund) {
        if (refund.payment() == null || refund.reference() == null) {
            return false;
        }
        try {
            return gateway.askRefund(refund.payment(), refund.reference())
                    .filter(sent -> sent.refund().equals(refund.what()) && sent.sending() != Gateway.Sending.FAILED)
                    .isPresent();
        } catch (Gateway.Trouble e) {
            throw new Refused("day", "The gateway could not be asked just now. " + e.getMessage());
        }
    }

    /** The order a payment was for, when the shop has the payment. */
    private @Nullable Long orderOf(String payment) {
        return jdbc.sql("select order_id from pay_in where payment = :payment")
                .param("payment", payment)
                .query(Long.class).optional().orElse(null);
    }

    /** What the shop has of these numbers, by number. */
    private Map<String, Ours> ours(String sql, Collection<String> ids) {
        var out = new HashMap<String, Ours>();
        var all = List.copyOf(ids);
        for (int i = 0; i < all.size(); i += AT_ONCE) {
            jdbc.sql(sql)
                    .param("gateway", gateway.name())
                    .param("ids", all.subList(i, Math.min(all.size(), i + AT_ONCE)))
                    .query(DailyMatch::ours).list()
                    .forEach(mine -> out.put(mine.what(), mine));
        }
        return out;
    }

    private static final String DIFFERENCES = """
            select d.id, d.day, d.gateway, d.what, d.kind, d.order_id, o.number, d.shop, d.theirs, d.found_at
              from pay_difference d left join orders o on o.id = d.order_id
            """;

    private static Difference difference(ResultSet rs, int n) throws SQLException {
        var what = rs.getString("what");
        return new Difference(rs.getLong("id"), rs.getObject("day", LocalDate.class), rs.getString("gateway"), what,
                what.startsWith("rfnd_"), Mismatch.valueOf(rs.getString("kind").toUpperCase(Locale.ROOT)),
                rs.getObject("order_id", Long.class), rs.getObject("number", Long.class), rs.getBigDecimal("shop"),
                rs.getBigDecimal("theirs"), rs.getObject("found_at", OffsetDateTime.class).toInstant());
    }

    private static Ours ours(ResultSet rs, int n) throws SQLException {
        return new Ours(rs.getString("what"), rs.getBigDecimal("amount"), rs.getLong("order_id"),
                rs.getString("payment"), rs.getString("reference"));
    }

    private static Matched matched(ResultSet rs, int n) throws SQLException {
        return new Matched(rs.getObject("day", LocalDate.class), rs.getString("gateway"),
                rs.getObject("matched_at", OffsetDateTime.class).toInstant(), rs.getInt("payments"),
                rs.getBigDecimal("paid"), rs.getInt("refunds"), rs.getBigDecimal("refunded"), rs.getBigDecimal("fees"),
                rs.getBigDecimal("settled"), rs.getInt("open"));
    }

    private static BigDecimal sum(List<BigDecimal> amounts) {
        return amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static boolean within(Instant at, Instant from, Instant to) {
        return !at.isBefore(from) && at.isBefore(to);
    }

    private static OffsetDateTime at(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    /** The gateway may take a while to answer: the database never waits for it in a transaction. */
    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The daily match calls the gateway, so it is called outside a transaction");
        }
    }
}

package app.shop.payments;

import java.math.BigDecimal;
import java.net.URI;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import app.shop.orders.Orders;
import app.shop.orders.Returns;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Paying orders online. Each try to pay an order is a link at the gateway, which the shopper pays on the gateway's own
 * page; a new try cancels the one before. Whatever tells the shop of a payment (the shopper's page, the gateway's own
 * message, or the shop asking every minute) only makes the shop ask the gateway, and what the gateway says is taken
 * once: the first money for an order that waits confirms it, as does money that comes within an hour after it lapsed,
 * while its things are still there (see Orders.paid). Other money, such as a second payment, goes back by itself, to
 * where it came from, and so does what was paid for an order that is cancelled or not delivered. No call to the
 * gateway is made while the database waits, so the methods that call it are called outside a transaction.
 */
@Service
public class Payments {

    /** How long a shopper has to pay on the gateway's page: Razorpay wants at least 15 minutes. */
    public static final Duration PAY_WITHIN = Duration.ofMinutes(20);

    /** How much longer than its link an order keeps its things: for a payment on its way when the link ended. */
    public static final Duration GRACE = Duration.ofMinutes(5);

    public static final String NOT_WAITING = "This order no longer waits for its payment.";
    public static final String PAID = "This order is paid.";
    public static final String NOT_NOW = "Paying online does not work just now. Please try again in a minute.";
    public static final String TOO_OFTEN = "This order was tried too often. Please place it again.";
    public static final String NOT_ONLINE = "This order was not paid online.";
    public static final String TOO_MUCH = "That is more than was paid online and not sent back yet.";
    public static final String NO_REFUND = "There is no such refund.";
    public static final String NOT_FAILED = "Only a refund that failed can be sent again.";
    public static final String SENT_AGAIN = "This refund was sent again already.";

    /** At most this many tries to pay one order. */
    static final int TRIES = 50;

    /** An open link with less time left than this is not given again: a new one is made. */
    private static final Duration ENOUGH_LEFT = Duration.ofMinutes(2);

    /** How many links or refunds are taken up at once. */
    private static final int AT_ONCE = 10;

    private static final Logger log = LoggerFactory.getLogger(Payments.class);
    private static final String DIGITS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    /** Where the shopper pays, and until when. */
    public record Started(URI url, Instant until) {}

    /** How paying an order stands, as its shopper sees it. */
    public enum PayStanding {
        /** No try yet, or the last one ended unpaid: the shopper may try again while the order waits. */
        NOT_PAID,
        /** A link is open: the shopper may be paying right now. */
        PAYING,
        /** Paid: the order is confirmed. */
        PAID,
        /** Money came, but too late or a second time: it goes back by itself, to where it came from. */
        GOING_BACK
    }

    /** How paying an order stands, with the link while one is open. */
    public record Paying(PayStanding standing, @Nullable URI url, @Nullable Instant until) {}

    /**
     * A try to pay an order, as the table keeps it. "askAt" is when the shop asks the gateway about it next; for a
     * link the shop took up to ask about, it says that it is still the one asking.
     */
    record Try(long id, long order, long number, UUID owner, int attempt, String gateway, @Nullable String link,
            @Nullable String url, BigDecimal amount, String status, Instant expires, @Nullable OffsetDateTime askAt) {}

    /** A new try, before the gateway has its link. */
    private record Attempt(long id, int attempt, Instant expires) {}

    /** Money of an order that was paid online: how it was paid, and how much came. */
    private record PaidIn(long id, String method, BigDecimal amount) {}

    /**
     * A refund to where the money came from that needs a person: one that failed and was not sent again, or one that
     * waits while the gateway says no, with the gateway's reason ("trouble"). "returnId" is the return it is for, if
     * any.
     */
    public record Stuck(long id, long orderId, long number, BigDecimal amount, String reference, boolean failed,
            @Nullable String trouble, Instant madeAt, @Nullable Long returnId) {}

    /**
     * A refund to where the money came from, as the table keeps it: "refund" is the gateway's number of it once it
     * has one, "before" when the shop last took it up before now.
     */
    private record Back(long id, String reference, BigDecimal amount, String payment, @Nullable String refund,
            @Nullable OffsetDateTime before) {}

    private final Gateway gateway;
    private final Orders orders;
    private final Returns returns;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final SecureRandom random = new SecureRandom();

    Payments(Gateway gateway, Orders orders, Returns returns, JdbcClient jdbc, PlatformTransactionManager transactions) {
        this.gateway = gateway;
        this.orders = orders;
        this.returns = returns;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactions);
    }

    /** Whether shoppers can pay online. */
    public boolean on() {
        return gateway.on();
    }

    /**
     * Where the shopper pays an order that waits: the open link again when it has time left, else a new one, and the
     * one before is cancelled first. "back" is the page of the shop the gateway sends the shopper back to.
     */
    public Started start(long number, URI back) {
        outside();
        if (!gateway.on()) {
            throw new Refused("pay", NOT_NOW);
        }
        var order = orders.withNumber(number).orElseThrow(() -> none(number));
        waits(order);
        for (var open : tries(order.id(), "open")) {
            if (open.gateway().equals(gateway.name()) && open.url() != null
                    && open.expires().isAfter(Instant.now().plus(ENOUGH_LEFT))) {
                return new Started(URI.create(open.url()), open.expires());
            }
            end(open);
        }
        var attempt = tx.execute(status -> {
            orders.lock(order.owner());
            // again with the lock: a payment, or another tap on "Pay", may have come in the meantime
            waits(orders.withNumber(number).orElseThrow(() -> none(number)));
            jdbc.sql("""
                    update pay_link set status = 'failed'
                     where order_id = :order and status = 'new' and made_at < now() - interval '2 minutes'
                    """)
                    .param("order", order.id()).update();
            boolean busy = jdbc.sql("""
                    select exists (select from pay_link where order_id = :order and status in ('new', 'open'))
                    """)
                    .param("order", order.id()).query(Boolean.class).single();
            if (busy) {
                throw new Refused("pay", NOT_NOW);
            }
            var tried = jdbc.sql("""
                    insert into pay_link (order_id, try, gateway, amount, expires_at)
                    select :order, coalesce(max(try), 0) + 1, :gateway, :amount, now() + make_interval(mins => :minutes)
                      from pay_link where order_id = :order
                    having coalesce(max(try), 0) < :tries
                    returning id, try, expires_at
                    """)
                    .param("order", order.id())
                    .param("gateway", gateway.name())
                    .param("amount", order.total())
                    .param("minutes", (int) PAY_WITHIN.toMinutes())
                    .param("tries", TRIES)
                    .query((rs, n) -> new Attempt(rs.getLong("id"), rs.getInt("try"), instant(rs, "expires_at")))
                    .optional();
            // the order keeps its things while the shopper pays, and a little longer; refused when it may not wait so
            // long, or is not to be paid online: then nothing is written down, and the gateway is not asked
            tried.ifPresent(a -> orders.waitFor(number, a.expires().plus(GRACE)));
            return tried;
        });
        var made = Objects.requireNonNull(attempt).orElseThrow(() -> new Refused("pay", TOO_OFTEN));
        Gateway.Made link;
        try {
            link = gateway.make(new Gateway.NewLink(number + "-" + made.attempt() + "-" + fresh(6), order.shown(),
                    order.total(), "Order " + order.shown(), order.address().name(), order.phone(), made.expires(),
                    back));
        } catch (Gateway.Trouble e) {
            log.warn("Payments: no link for order {}: {}", order.shown(), e.getMessage());
            jdbc.sql("update pay_link set status = 'failed' where id = :id and status = 'new'")
                    .param("id", made.id()).update();
            throw new Refused("pay", NOT_NOW);
        }
        int opened = jdbc.sql("""
                update pay_link set link = :link, url = :url, status = 'open', ask_at = now() + interval '1 minute'
                 where id = :id and status = 'new'
                """)
                .param("link", link.link()).param("url", link.url().toString()).param("id", made.id())
                .update();
        if (opened == 0) {
            // the gateway took so long that the try was given up: nobody may pay this link
            try {
                gateway.cancel(link.link());
            } catch (Gateway.Trouble e) {
                log.warn("Payments: link {} of order {} could not be cancelled: {}", link.link(), order.shown(),
                        e.getMessage());
            }
            throw new Refused("pay", NOT_NOW);
        }
        return new Started(link.url(), made.expires());
    }

    /**
     * How paying an order stands. An open link is asked about first, but not more than once in a few seconds: the
     * shopper's page asks while it waits.
     */
    public Paying standing(long number) {
        outside();
        var order = orders.withNumber(number).orElseThrow(() -> none(number));
        for (var open : tries(order.id(), "open")) {
            if (open.gateway().equals(gateway.name())) {
                claim("""
                        select id from pay_link
                         where id = :id and status = 'open' and (asked_at is null or asked_at < now() - interval '3 seconds')
                           for update skip locked
                        """, Map.of("id", open.id())).forEach(this::refresh);
            }
        }
        if (paid(order.id())) {
            return new Paying(PayStanding.PAID, null, null);
        }
        boolean back = jdbc.sql("select exists (select from pay_in where order_id = :order and not kept)")
                .param("order", order.id()).query(Boolean.class).single();
        if (back) {
            return new Paying(PayStanding.GOING_BACK, null, null);
        }
        return tries(order.id(), "open").stream().filter(t -> t.url() != null).findFirst()
                .map(t -> new Paying(PayStanding.PAYING, URI.create(Objects.requireNonNull(t.url())), t.expires()))
                .orElse(new Paying(PayStanding.NOT_PAID, null, null));
    }

    /**
     * Writes down money of an order paid online to go back to where it came from, such as for things sent back: at
     * most what was paid and not sent back yet. The shop sends it within a minute, and asks how it went until it went.
     * "returnId" is the return it is for, if any: asked again for the same return, it does nothing more. "staff" is who
     * asked for it, if anyone. It joins the caller's transaction, if there is one.
     */
    public void giveBack(long number, BigDecimal amount, @Nullable Long returnId, @Nullable Long staff) {
        if (amount.signum() <= 0 || amount.scale() > 2) {
            throw new IllegalArgumentException("An amount as the shop does not send it");
        }
        tx.executeWithoutResult(status -> {
            var order = orders.withNumber(number).orElseThrow(() -> none(number));
            // one at a time for a payment, so that two together cannot send back more than came
            var paidIn = kept(order.id()).orElseThrow(() -> new Refused("amount", NOT_ONLINE));
            // asked only now, each in a statement of its own: so they see what one who held the lock just wrote down
            if (returnId != null && jdbc.sql("select exists (select from refund where return_id = :return)")
                    .param("return", returnId).query(Boolean.class).single()) {
                return;
            }
            if (amount.compareTo(paidIn.amount().subtract(sentBack(paidIn.id()))) > 0) {
                throw new Refused("amount", TOO_MUCH);
            }
            back(order.id(), paidIn.id(), paidIn.method(), amount, returnId, staff);
        });
    }

    /**
     * An order paid online was cancelled, or not delivered: all that was paid for it and not sent back yet goes back to
     * where it came from, within the transaction that cancelled it. The shopper's text says so already.
     */
    @EventListener
    void refundDue(Orders.RefundDue due) {
        tx.executeWithoutResult(status -> {
            var order = orders.withNumber(due.number()).orElseThrow(() -> none(due.number()));
            kept(order.id()).ifPresent(paidIn -> {
                var left = paidIn.amount().subtract(sentBack(paidIn.id()));
                if (left.signum() > 0) {
                    back(order.id(), paidIn.id(), paidIn.method(), left, null, null);
                }
            });
        });
    }

    /**
     * Things sent back from an order paid online are back and fine: their money goes back to where it came from, within
     * the transaction that took them back. The return is refunded once the gateway says the money went.
     */
    @EventListener
    void moneyDue(Returns.MoneyDue due) {
        giveBack(due.number(), due.amount(), due.returnId(), null);
    }

    /** The money that was kept for an order, locked, so that two together cannot send back more than came. */
    private Optional<PaidIn> kept(long order) {
        return jdbc.sql("""
                select id, method, amount from pay_in
                 where order_id = :order and kept
                   for update
                """)
                .param("order", order)
                .query((rs, n) -> new PaidIn(rs.getLong("id"), rs.getString("method"), rs.getBigDecimal("amount")))
                .optional();
    }

    /**
     * What goes back, or went back, of money that was kept, with what is on its way. Asked in a statement of its own,
     * after the lock: so it sees what one who held the lock just wrote down.
     */
    private BigDecimal sentBack(long paidIn) {
        return jdbc.sql("select coalesce(sum(amount), 0) from refund where pay_in_id = :paidIn and status <> 'failed'")
                .param("paidIn", paidIn)
                .query(BigDecimal.class).single();
    }

    /** The gateway's name, as the tables keep it: razorpay or pretend; none when paying online is not set up. */
    public String gateway() {
        return gateway.name();
    }

    /** The refunds that need a person, the oldest first: at most "most". */
    public List<Stuck> stuck(int most) {
        return jdbc.sql(STUCK + """
                 where r.method = 'source'
                   and (r.status = 'failed' and r.replaced_by is null or r.status = 'pending' and r.trouble is not null)
                 order by r.made_at, r.id
                 limit :most
                """)
                .param("most", most)
                .query(Payments::stuck).list();
    }

    /**
     * Sends a refund that failed again: a new refund of the same money to the same place, for the same return, with a
     * number of its own, which counts in the failed one's place. Never more than came and did not go back yet. The
     * shop sends it within a minute. Gives the new refund. "staff" is who asked. Joins the caller's transaction.
     */
    public Stuck again(long refund, long staff) {
        return Objects.requireNonNull(tx.execute(status -> {
            var failed = jdbc.sql("""
                    select order_id, return_id, amount, status, replaced_by, pay_in_id, sent_to
                      from refund where id = :id
                       for update
                    """)
                    .param("id", refund)
                    .query().listOfRows().stream().findFirst().orElseThrow(() -> new NotFound(NO_REFUND));
            if (!"failed".equals(failed.get("status")) || failed.get("pay_in_id") == null) {
                throw new Refused("refund", NOT_FAILED);
            }
            if (failed.get("replaced_by") != null) {
                throw new Refused("refund", SENT_AGAIN);
            }
            long paidIn = ((Number) Objects.requireNonNull(failed.get("pay_in_id"))).longValue();
            var amount = (BigDecimal) Objects.requireNonNull(failed.get("amount"));
            // one at a time for a payment, as when money is given back
            var came = jdbc.sql("select amount from pay_in where id = :paidIn for update")
                    .param("paidIn", paidIn).query(BigDecimal.class).single();
            if (amount.compareTo(came.subtract(sentBack(paidIn))) > 0) {
                throw new Refused("refund", TOO_MUCH);
            }
            var returnId = (Number) failed.get("return_id");
            long made = back(((Number) Objects.requireNonNull(failed.get("order_id"))).longValue(), paidIn,
                    (String) Objects.requireNonNull(failed.get("sent_to")), amount,
                    returnId == null ? null : returnId.longValue(), staff);
            jdbc.sql("update refund set replaced_by = :made where id = :id").param("made", made).param("id", refund)
                    .update();
            return jdbc.sql(STUCK + " where r.id = :id").param("id", made).query(Payments::stuck).single();
        }));
    }

    /**
     * The gateway said by itself that something happened to a link: it is asked about it at the next sweep, within a
     * minute. "event" is the gateway's number of what it said: the same said again is taken once.
     */
    void heard(@Nullable String event, String kind, String link) {
        once(event, kind, () -> jdbc.sql("""
                update pay_link set ask_at = now()
                 where link = :link and gateway = :gateway and made_at > now() - interval '7 days'
                """)
                .param("link", link).param("gateway", gateway.name())
                .update());
    }

    /** The gateway said by itself how a refund stands. */
    void heard(@Nullable String event, String kind, String refund, Gateway.Sending sending) {
        once(event, kind, () -> {
            if (sending != Gateway.Sending.PENDING) {
                var status = status(sending);
                went(status, jdbc.sql("""
                        update refund set status = :status, sent_at = case when :status = 'sent' then now() end,
                                          trouble = case when :status = 'failed' then 'The gateway said it failed.' end
                         where gateway_refund = :refund and status = 'pending'
                        returning return_id
                        """)
                        .param("status", status).param("refund", refund)
                        .query(Long.class)
                        .list());
            }
        });
    }

    /**
     * Refunds for returns that went, as the gateway says, refund their returns, in the transaction that writes it down:
     * each gets its credit note, and its shopper a text. "returns" are those of the refunds whose status was written.
     */
    private void went(String status, List<@Nullable Long> returns) {
        if ("sent".equals(status)) {
            returns.stream().filter(Objects::nonNull).forEach(this.returns::sentBack);
        }
    }

    /**
     * What the shop does every minute, for at most until "until": a try that never reached the gateway ends, every
     * link that is due is asked about, and money to go back is sent, or asked about.
     */
    void sweep(Instant until) {
        outside();
        jdbc.sql("update pay_link set status = 'failed' where status = 'new' and made_at < now() - interval '2 minutes'")
                .update();
        jdbc.sql("delete from pay_event where came_at < now() - interval '30 days'").update();
        if (!gateway.on()) {
            return;
        }
        asking:
        while (Instant.now().isBefore(until)) {
            var due = claim("""
                    select id from pay_link
                     where ask_at <= now() and gateway = :gateway and link is not null
                     order by ask_at
                     limit :most
                       for update skip locked
                    """, Map.of("gateway", gateway.name(), "most", AT_ONCE));
            for (var link : due) {
                boolean reached;
                try {
                    reached = refresh(link);
                } catch (RuntimeException e) {
                    // asked again in a minute, when the shop's hold on it ends
                    log.error("Payments: link {} of order {} could not be settled", link.link(),
                            Orders.shown(link.number()), e);
                    reached = true;
                }
                if (!reached || !Instant.now().isBefore(until)) {
                    // the others are asked again in a minute, when the shop's hold on them ends
                    break asking;
                }
            }
            if (due.size() < AT_ONCE) {
                break;
            }
        }
        sendBack(until);
    }

    /**
     * Ends an open link before a new one is made, so that an order is never paid on two: it is cancelled at the
     * gateway, and one that was paid in the meantime is taken.
     */
    private void end(Try open) {
        if (!open.gateway().equals(gateway.name()) || open.link() == null) {
            // a link of a gateway the shop no longer uses: nobody pays it through this shop any more
            jdbc.sql("update pay_link set status = 'cancelled', ask_at = null where id = :id and status = 'open'")
                    .param("id", open.id()).update();
            return;
        }
        boolean cancelled;
        try {
            cancelled = gateway.cancel(open.link());
        } catch (Gateway.Trouble e) {
            log.warn("Payments: link {} of order {} could not be cancelled: {}", open.link(),
                    Orders.shown(open.number()), e.getMessage());
            throw new Refused("pay", NOT_NOW);
        }
        if (cancelled) {
            // asked once more when it would have ended: a payment may have been on its way
            jdbc.sql("""
                    update pay_link set status = 'cancelled', ask_at = expires_at + make_interval(mins => :grace)
                     where id = :id and status = 'open'
                    """)
                    .param("grace", (int) GRACE.toMinutes()).param("id", open.id())
                    .update();
            return;
        }
        // it was paid, or it ended, or another tap cancelled it: what the gateway says decides
        claim("select id from pay_link where id = :id for update", Map.of("id", open.id())).forEach(this::refresh);
        var now = jdbc.sql("select status from pay_link where id = :id").param("id", open.id())
                .query(String.class).single();
        if (now.equals("open")) {
            throw new Refused("pay", NOT_NOW);
        }
    }

    /**
     * Takes up links to ask the gateway about, as "due" picks them (by their ids, locked): for a minute, so that no
     * one else asks at the same moment, and what the gateway says by itself in the meantime is not lost. A link the
     * shop could not finish asking about is asked again once the minute is over.
     */
    private List<Try> claim(String due, Map<String, ?> params) {
        return jdbc.sql("""
                with due as (%s)
                update pay_link l set asked_at = now(), ask_at = now() + interval '1 minute'
                  from due, orders o
                 where l.id = due.id and o.id = l.order_id
                returning l.id, l.order_id, o.number, o.owner, l.try, l.gateway, l.link, l.url, l.amount, l.status,
                          l.expires_at, l.ask_at
                """.formatted(due))
                .params(params)
                .query(Payments::attempt)
                .list();
    }

    /**
     * Asks the gateway about a link the shop took up, takes what was paid on it, and says when to ask again: in a
     * minute while it is open, or something could not be taken yet; once more when it would have ended, for a payment
     * that was on its way; never once it is paid; and never after a week, when it is for a person. False when the
     * gateway could not be reached at all.
     */
    private boolean refresh(Try link) {
        if (link.link() == null || !link.gateway().equals(gateway.name())) {
            return true;
        }
        Gateway.Asked asked;
        try {
            asked = gateway.ask(link.link());
        } catch (Gateway.Trouble e) {
            log.warn("Payments: could not ask about link {} of order {}: {}", link.link(),
                    Orders.shown(link.number()), e.getMessage());
            asked(link, null, "soon");
            return !down(e);
        }
        int captured = 0;
        boolean all = true;
        for (var payment : asked.payments()) {
            if (payment.captured()) {
                captured++;
                all &= take(link, payment);
            }
        }
        // "paid" only once its money is taken: a payment that is still on its way is asked about again
        var state = switch (asked.state()) {
            case OPEN -> "open";
            case PAID -> captured > 0 && all ? "paid" : "open";
            case EXPIRED -> "expired";
            case CANCELLED -> "cancelled";
        };
        String next;
        if (!all || state.equals("open")) {
            next = "soon";
        } else if (state.equals("paid")) {
            next = "never";
        } else {
            next = "last";
        }
        asked(link, state, next);
        return true;
    }

    /**
     * Writes down what the gateway said of a link the shop took up ("state", or null when it could not be asked) and
     * when to ask again: "soon", once more when it would have ended ("last"), or "never". When the gateway said
     * something by itself in the meantime, or someone else took the link up, the next ask stays as it is now.
     */
    private void asked(Try link, @Nullable String state, String next) {
        jdbc.sql("""
                update pay_link
                   set status = case when cast(:state as text) is null then status
                                     when status = 'open' or :state = 'paid' then :state
                                     else status end,
                       ask_at = case when ask_at is distinct from cast(:held as timestamptz) then ask_at
                                     when made_at < now() - interval '7 days' then null
                                     when :next = 'soon' then now() + interval '1 minute'
                                     when :next = 'last' and now() < expires_at + make_interval(mins => :grace)
                                          then expires_at + make_interval(mins => :grace)
                                     else null end
                 where id = :id
                """)
                .param("state", state)
                .param("held", link.askAt())
                .param("next", next)
                .param("grace", (int) GRACE.toMinutes())
                .param("id", link.id())
                .update();
    }

    /**
     * Takes money the gateway has for an order, once: the first money for the order, of its whole amount, confirms it
     * when Orders.paid says it can; any other goes back whole, and the shopper is told. False when it could not be
     * taken just now: it is taken when the link is asked about again.
     */
    private boolean take(Try link, Gateway.Taken payment) {
        try {
            tx.executeWithoutResult(status -> {
                // one at a time for an order: the shopper's page, the gateway's message and the sweep may come at once
                orders.lock(link.owner());
                boolean known = jdbc.sql("select exists (select from pay_in where payment = :payment)")
                        .param("payment", payment.payment()).query(Boolean.class).single();
                if (known) {
                    return;
                }
                var order = orders.withNumber(link.number()).orElseThrow(() -> none(link.number()));
                // asked last, as it confirms the order
                boolean keep = !paid(link.order()) && payment.amount().compareTo(order.total()) == 0
                        && orders.paid(link.number());
                long paidIn = jdbc.sql("""
                        insert into pay_in (order_id, link_id, gateway, payment, method, amount, paid_at, kept)
                        values (:order, :link, :gateway, :payment, :method, :amount, :at, :kept)
                        returning id
                        """)
                        .param("order", link.order())
                        .param("link", link.id())
                        .param("gateway", link.gateway())
                        .param("payment", payment.payment())
                        .param("method", payment.method())
                        .param("amount", payment.amount())
                        .param("at", OffsetDateTime.ofInstant(payment.at(), java.time.ZoneOffset.UTC))
                        .param("kept", keep)
                        .query(Long.class).single();
                if (!keep) {
                    log.info("Payments: money for order {} goes back: the order could not take it, or was paid already",
                            order.shown());
                    back(link.order(), paidIn, payment.method(), payment.amount(), null, null);
                    orders.moneyBack(link.number(), payment.amount());
                }
            });
            return true;
        } catch (Refused | DuplicateKeyException e) {
            // the order's time ended at that very moment, or another server took the same payment: asked again
            log.info("Payments: a payment for order {} is taken on the next ask: {}", Orders.shown(link.number()),
                    e.getMessage());
            return false;
        }
    }

    /**
     * Writes down money to go back to where it came from, "to" as how it was paid: it is sent by the next sweep. Gives
     * its id.
     */
    private long back(long order, long paidIn, String to, BigDecimal amount, @Nullable Long returnId,
            @Nullable Long staff) {
        return jdbc.sql("""
                insert into refund (order_id, return_id, amount, method, sent_to, reference, made_by, status, pay_in_id)
                values (:order, :return, :amount, 'source', :to, :reference, :staff, 'pending', :paidIn)
                returning id
                """)
                .param("order", order)
                .param("return", returnId)
                .param("amount", amount)
                .param("to", to)
                .param("reference", "R" + fresh(15))
                .param("staff", staff)
                .param("paidIn", paidIn)
                .query(Long.class).single();
    }

    private static final String STUCK = """
            select r.id, r.order_id, o.number, r.amount, r.reference, r.status, r.trouble, r.made_at, r.return_id
              from refund r join orders o on o.id = r.order_id
            """;

    private static Stuck stuck(ResultSet rs, int n) throws SQLException {
        return new Stuck(rs.getLong("id"), rs.getLong("order_id"), rs.getLong("number"), rs.getBigDecimal("amount"),
                rs.getString("reference"), "failed".equals(rs.getString("status")), rs.getString("trouble"),
                rs.getObject("made_at", OffsetDateTime.class).toInstant(), rs.getObject("return_id", Long.class));
    }

    /**
     * Sends money that is to go back, or asks how it stands: at once at first, then once an hour until it went, and once
     * an hour too while the gateway says no. Each refund is taken up by one only, so that no two send it at the same
     * moment; and the gateway sends nothing twice for the shop's own number of a refund.
     */
    private void sendBack(Instant until) {
        while (Instant.now().isBefore(until)) {
            var due = jdbc.sql("""
                    with due as (
                      select r.id, r.asked_at
                        from refund r join pay_in i on i.id = r.pay_in_id
                       where r.status = 'pending' and i.gateway = :gateway
                         and (r.asked_at is null
                              or r.asked_at < now() - case when r.gateway_refund is null and r.trouble is null
                                                           then interval '1 minute' else interval '1 hour' end)
                       order by r.id
                       limit :most
                         for update of r skip locked
                    )
                    update refund r set asked_at = now()
                      from due, pay_in i
                     where r.id = due.id and i.id = r.pay_in_id
                    returning r.id, r.reference, r.amount, i.payment, r.gateway_refund, due.asked_at as before
                    """)
                    .param("gateway", gateway.name())
                    .param("most", AT_ONCE)
                    .query((rs, n) -> new Back(rs.getLong("id"), rs.getString("reference"), rs.getBigDecimal("amount"),
                            rs.getString("payment"), rs.getString("gateway_refund"),
                            rs.getObject("before", OffsetDateTime.class)))
                    .list();
            for (var refund : due) {
                boolean reached;
                try {
                    reached = send(refund);
                } catch (RuntimeException e) {
                    // taken up again in a minute
                    log.error("Payments: refund {} could not be sent", refund.reference(), e);
                    reached = true;
                }
                if (!reached) {
                    return;
                }
            }
            if (due.size() < AT_ONCE) {
                return;
            }
        }
    }

    /** Sends one refund, or asks how it stands. False when the gateway could not be reached: the rest wait. */
    private boolean send(Back refund) {
        Optional<Gateway.Sent> sent;
        try {
            if (refund.refund() == null && refund.before() == null) {
                sent = Optional.of(gateway.refund(refund.payment(), refund.amount(), refund.reference()));
            } else {
                sent = gateway.askRefund(refund.payment(), refund.reference());
                if (sent.isEmpty() && refund.refund() == null) {
                    // the answer to the first try never came, and the gateway has no such refund: it is sent now
                    sent = Optional.of(gateway.refund(refund.payment(), refund.amount(), refund.reference()));
                }
            }
        } catch (Gateway.Trouble e) {
            log.warn("Payments: refund {} could not go: {}", refund.reference(), e.getMessage());
            if (e.status() == 400 || e.status() == 404) {
                // the gateway said no: for a while, such as when the shop's balance there is too low for the moment, or
                // for good, such as for money that went back whole already. Its reason is kept for a person to see, and
                // the refund is tried again once an hour, with the same number of the shop's, until it is 3 days old:
                // then it has failed, and a person looks into it
                var why = e.getMessage() == null || e.getMessage().isBlank() ? "The gateway said no." : e.getMessage();
                jdbc.sql("""
                        update refund set trouble = :why,
                                          status = case when made_at < now() - interval '3 days' then 'failed'
                                                        else status end
                         where id = :id and status = 'pending'
                        """)
                        .param("why", why).param("id", refund.id()).update();
                return true;
            }
            return !down(e);
        }
        if (sent.isEmpty()) {
            // the gateway gave a number for it, but cannot find it now: asked again in an hour
            return true;
        }
        var status = status(sent.get().sending());
        var gatewayRefund = sent.get().refund();
        tx.executeWithoutResult(t -> went(status, jdbc.sql("""
                update refund set gateway_refund = coalesce(gateway_refund, :refund), status = :status,
                                  sent_at = case when :status = 'sent' then now() end,
                                  trouble = case when :status = 'failed' then 'The gateway said it failed.' end
                 where id = :id and status = 'pending'
                returning return_id
                """)
                .param("refund", gatewayRefund)
                .param("status", status)
                .param("id", refund.id())
                .query(Long.class)
                .list()));
        return true;
    }

    /** Does what the gateway said, together with writing down its number: once, also when it is said again. */
    private void once(@Nullable String event, String kind, Runnable what) {
        tx.executeWithoutResult(status -> {
            boolean first = event == null
                    || jdbc.sql("insert into pay_event (id, kind) values (:id, :kind) on conflict do nothing")
                            .param("id", event).param("kind", kind).update() == 1;
            if (first) {
                what.run();
            }
        });
    }

    /** Refused unless the order waits for its payment. */
    private void waits(Orders.Order order) {
        if (paid(order.id())) {
            throw new Refused("pay", PAID);
        }
        if (order.status() != Orders.Status.WAITING || !order.open()) {
            throw new Refused("pay", NOT_WAITING);
        }
    }

    private boolean paid(long order) {
        return jdbc.sql("select exists (select from pay_in where order_id = :order and kept)")
                .param("order", order).query(Boolean.class).single();
    }

    private List<Try> tries(long order, String status) {
        return jdbc.sql("""
                select l.id, l.order_id, o.number, o.owner, l.try, l.gateway, l.link, l.url, l.amount, l.status,
                       l.expires_at, l.ask_at
                  from pay_link l join orders o on o.id = l.order_id
                 where l.order_id = :order and l.status = :status
                 order by l.try desc
                """)
                .param("order", order).param("status", status)
                .query(Payments::attempt).list();
    }

    private static Try attempt(ResultSet rs, int n) throws SQLException {
        return new Try(rs.getLong("id"), rs.getLong("order_id"), rs.getLong("number"),
                rs.getObject("owner", UUID.class), rs.getInt("try"), rs.getString("gateway"), rs.getString("link"),
                rs.getString("url"), rs.getBigDecimal("amount"), rs.getString("status"), instant(rs, "expires_at"),
                rs.getObject("ask_at", OffsetDateTime.class));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    /** As the table keeps how a refund stands. */
    private static String status(Gateway.Sending sending) {
        return switch (sending) {
            case PENDING -> "pending";
            case SENT -> "sent";
            case FAILED -> "failed";
        };
    }

    /** Whether the gateway as a whole does not work just now, rather than saying no to one thing. */
    private static boolean down(Gateway.Trouble e) {
        return e.status() == 0 || e.status() == 401 || e.status() == 429 || e.status() >= 500;
    }

    private static NotFound none(long number) {
        // every order number has 9 digits: any other number is shown as it came
        var shown = number >= 100_000_000L && number <= 999_999_999L ? Orders.shown(number) : Long.toString(number);
        return new NotFound("There is no order " + shown + ".");
    }

    /** The gateway may take seconds to answer: the database never waits for it in a transaction. */
    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Payments calls the gateway, so it is called outside a transaction");
        }
    }

    private String fresh(int length) {
        var out = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            out.append(DIGITS.charAt(random.nextInt(DIGITS.length())));
        }
        return out.toString();
    }
}

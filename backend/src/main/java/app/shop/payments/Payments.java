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
import app.shop.platform.NotFound;
import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * once: the first money for an order that waits confirms it. Money for an order that no longer waits, or a second time,
 * goes back by itself, to where it came from. No call to the gateway is made while the database waits, so the methods
 * that call it are called outside a transaction.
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
    public enum Standing {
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
    public record Paying(Standing standing, @Nullable URI url, @Nullable Instant until) {}

    /**
     * A try to pay an order, as the table keeps it. "askAt" is when the shop asks the gateway about it next; for a
     * link the shop took up to ask about, it says that it is still the one asking.
     */
    record Try(long id, long order, long number, UUID owner, int attempt, String gateway, @Nullable String link,
            @Nullable String url, BigDecimal amount, String status, Instant expires, @Nullable OffsetDateTime askAt) {}

    /** A new try, before the gateway has its link. */
    private record Attempt(long id, int attempt, Instant expires) {}

    /** Money of an order that was paid online, and how much of it was not sent back yet. */
    private record PaidIn(long id, String method, BigDecimal rest) {}

    /**
     * A refund to where the money came from, as the table keeps it: "refund" is the gateway's number of it once it
     * has one, "before" when the shop last took it up before now.
     */
    private record Back(long id, String reference, BigDecimal amount, String payment, @Nullable String refund,
            @Nullable OffsetDateTime before) {}

    private final Gateway gateway;
    private final Orders orders;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final SecureRandom random = new SecureRandom();

    Payments(Gateway gateway, Orders orders, JdbcClient jdbc, PlatformTransactionManager transactions) {
        this.gateway = gateway;
        this.orders = orders;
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
            return jdbc.sql("""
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
            return new Paying(Standing.PAID, null, null);
        }
        boolean back = jdbc.sql("select exists (select from pay_in where order_id = :order and not kept)")
                .param("order", order.id()).query(Boolean.class).single();
        if (back) {
            return new Paying(Standing.GOING_BACK, null, null);
        }
        return tries(order.id(), "open").stream().filter(t -> t.url() != null).findFirst()
                .map(t -> new Paying(Standing.PAYING, URI.create(Objects.requireNonNull(t.url())), t.expires()))
                .orElse(new Paying(Standing.NOT_PAID, null, null));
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
            var paidIn = jdbc.sql("""
                    select i.id, i.method,
                           i.amount - coalesce((select sum(r.amount) from refund r
                                                 where r.pay_in_id = i.id and r.status <> 'failed'), 0) as rest
                      from pay_in i
                     where i.order_id = :order and i.kept
                       for update of i
                    """)
                    .param("order", order.id())
                    .query((rs, n) -> new PaidIn(rs.getLong("id"), rs.getString("method"), rs.getBigDecimal("rest")))
                    .optional()
                    .orElseThrow(() -> new Refused("amount", NOT_ONLINE));
            if (returnId != null && jdbc.sql("select exists (select from refund where return_id = :return)")
                    .param("return", returnId).query(Boolean.class).single()) {
                return;
            }
            if (amount.compareTo(paidIn.rest()) > 0) {
                throw new Refused("amount", TOO_MUCH);
            }
            back(order.id(), paidIn.id(), paidIn.method(), amount, returnId, staff);
        });
    }

    /** The gateway's name, as the tables keep it. */
    String gateway() {
        return gateway.name();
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
                jdbc.sql("""
                        update refund set status = :status, sent_at = case when :status = 'sent' then now() end,
                                          trouble = case when :status = 'failed' then 'The gateway said it failed.' end
                         where gateway_refund = :refund and status = 'pending'
                        """)
                        .param("status", status(sending)).param("refund", refund)
                        .update();
            }
        });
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
     * Takes money the gateway has for an order, once: the first money for an order that waits, of its whole amount,
     * confirms it; any other goes back whole. False when it could not be taken just now: it is taken when the link is
     * asked about again.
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
                boolean keep = !paid(link.order()) && order.status() == Orders.Status.WAITING && order.open()
                        && payment.amount().compareTo(order.total()) == 0;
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
                if (keep) {
                    orders.confirm(link.number());
                    // paid: nothing is due at the door
                    jdbc.sql("""
                            update payment set method = 'online', status = 'paid', changed_at = now()
                             where order_id = :order
                            """)
                            .param("order", link.order()).update();
                } else {
                    log.info("Payments: money for order {} goes back: the order no longer waited, or was paid already",
                            order.shown());
                    back(link.order(), paidIn, payment.method(), payment.amount(), null, null);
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

    /** Writes down money to go back to where it came from: it is sent by the next sweep. */
    private void back(long order, long paidIn, String method, BigDecimal amount, @Nullable Long returnId,
            @Nullable Long staff) {
        jdbc.sql("""
                insert into refund (order_id, return_id, amount, method, sent_to, reference, made_by, status, pay_in_id)
                values (:order, :return, :amount, 'source', :to, :reference, :staff, 'pending', :paidIn)
                """)
                .param("order", order)
                .param("return", returnId)
                .param("amount", amount)
                .param("to", method)
                .param("reference", "R" + fresh(15))
                .param("staff", staff)
                .param("paidIn", paidIn)
                .update();
    }

    /**
     * Sends money that is to go back, or asks how it stands: at once at first, then once an hour until it went. Each
     * refund is taken up by one only, so that no two send it at the same moment; and the gateway sends nothing twice
     * for the shop's own number of a refund.
     */
    private void sendBack(Instant until) {
        while (Instant.now().isBefore(until)) {
            var due = jdbc.sql("""
                    with due as (
                      select r.id, r.asked_at
                        from refund r join pay_in i on i.id = r.pay_in_id
                       where r.status = 'pending' and i.gateway = :gateway
                         and (r.asked_at is null
                              or r.asked_at < now() - case when r.gateway_refund is null then interval '1 minute'
                                                           else interval '1 hour' end)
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
                // the gateway said no for good, such as for money that went back whole already: a person looks
                var why = e.getMessage() == null || e.getMessage().isBlank() ? "The gateway said no." : e.getMessage();
                jdbc.sql("update refund set status = 'failed', trouble = :why where id = :id and status = 'pending'")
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
        jdbc.sql("""
                update refund set gateway_refund = coalesce(gateway_refund, :refund), status = :status,
                                  sent_at = case when :status = 'sent' then now() end,
                                  trouble = case when :status = 'failed' then 'The gateway said it failed.' end
                 where id = :id and status = 'pending'
                """)
                .param("refund", sent.get().refund())
                .param("status", status)
                .param("id", refund.id())
                .update();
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

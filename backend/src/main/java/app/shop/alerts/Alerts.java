package app.shop.alerts;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;

import app.shop.catalogue.Catalogue;
import app.shop.catalogue.Product;
import app.shop.customer.Phone;
import app.shop.messages.Outbox;
import app.shop.messages.SmsText;
import app.shop.platform.Refused;
import app.shop.price.Prices;
import app.shop.stock.Stock;
import app.shop.stock.StockChanged;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * "Tell me when it is back": a shopper who signed in agrees to one text about one thing that is sold out, and one email
 * when their account has an email address, and the message goes out once, as soon as the thing can be bought again.
 * Every change of the stock of the thing tries, so a message that could not go out with one change goes out with the
 * next.
 */
@Service
public class Alerts {

    /** How many alerts of one account can wait at the same time. */
    public static final int MOST = 50;

    /**
     * An alert that waits for its thing: "kind" is the product in one colour and one size. "onSale" is false while the
     * shop does not sell it; the alert waits on, in case it comes back.
     */
    public record Alert(Product product, Product.Variant kind, boolean onSale, Instant asked) {}

    /** An alert was asked for. If the thing came back in the moment between, the text goes now. */
    record Asked(long variant) {}

    private final JdbcClient jdbc;
    private final Catalogue catalogue;
    private final Prices prices;
    private final Stock stock;
    private final Outbox outbox;
    private final ApplicationEventPublisher events;

    Alerts(JdbcClient jdbc, Catalogue catalogue, Prices prices, Stock stock, Outbox outbox,
            ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.catalogue = catalogue;
        this.prices = prices;
        this.stock = stock;
        this.outbox = outbox;
        this.events = events;
    }

    /** The alerts of an account that wait, newest first. */
    public List<Alert> waiting(long customer) {
        var asked = new HashMap<Long, Instant>();
        var variants = new ArrayList<Long>();
        jdbc.sql("""
                select variant_id, asked_at from alert_request
                where customer_id = :customer and sent_at is null and stopped_at is null
                order by asked_at desc, id desc
                """)
                .param("customer", customer)
                .query(rs -> {
                    variants.add(rs.getLong("variant_id"));
                    asked.put(rs.getLong("variant_id"), rs.getTimestamp("asked_at").toInstant());
                });
        if (variants.isEmpty()) {
            return List.of();
        }
        var kinds = new HashMap<Long, Product>();
        catalogue.products(List.copyOf(catalogue.productsOf(variants)))
                .forEach(p -> p.variants().forEach(v -> kinds.put(v.id(), p)));
        var priced = prices.now(variants);
        var alerts = new ArrayList<Alert>();
        for (long variant : variants) {
            var product = kinds.get(variant);
            if (product != null) {
                var kind = product.variants().stream().filter(v -> v.id() == variant).findFirst().orElseThrow();
                alerts.add(new Alert(product, kind, onSale(product, kind, priced.containsKey(variant)),
                        asked.get(variant)));
            }
        }
        return alerts;
    }

    /**
     * An alert as the shop keeps it, for the copy of a shopper's data: what it is about ("name" is empty for a product
     * the shop took away), the words they agreed to, and when it was asked for, sent or stopped.
     */
    public record Kept(String name, String colour, String size, String wording, Instant asked, @Nullable Instant sent,
            @Nullable Instant stopped) {}

    /** Every alert of an account, oldest first, also those that were sent or stopped. */
    public List<Kept> everyOf(long customer) {
        record Row(long variant, String wording, Instant asked, @Nullable Instant sent, @Nullable Instant stopped) {}
        var rows = jdbc.sql("""
                select variant_id, wording, asked_at, sent_at, stopped_at from alert_request
                where customer_id = :customer
                order by asked_at, id
                """)
                .param("customer", customer)
                .query((rs, n) -> {
                    var sent = rs.getTimestamp("sent_at");
                    var stopped = rs.getTimestamp("stopped_at");
                    return new Row(rs.getLong("variant_id"), rs.getString("wording"),
                            rs.getTimestamp("asked_at").toInstant(), sent == null ? null : sent.toInstant(),
                            stopped == null ? null : stopped.toInstant());
                })
                .list();
        if (rows.isEmpty()) {
            return List.of();
        }
        var kinds = new HashMap<Long, Product>();
        catalogue.products(List.copyOf(catalogue.productsOf(rows.stream().map(Row::variant).distinct().toList())))
                .forEach(p -> p.variants().forEach(v -> kinds.put(v.id(), p)));
        return rows.stream().map(r -> {
            var product = kinds.get(r.variant());
            var kind = product == null ? null
                    : product.variants().stream().filter(v -> v.id() == r.variant()).findFirst().orElse(null);
            return new Kept(product == null ? "" : product.name(), kind == null ? "" : kind.colour(),
                    kind == null ? "" : kind.size(), r.wording(), r.asked(), r.sent(), r.stopped());
        }).toList();
    }

    /**
     * What a shopper agrees to, word for word: one text to the number of the account, about one thing that is on sale
     * and sold out, and one email when the account has an email address. The address itself is not in the words.
     */
    public String offer(Phone phone, long variant) {
        var thing = named(variant).orElseThrow(() -> new Refused("variant", "This is not sold any more."));
        if (left(variant) > 0) {
            throw new Refused("variant", "Good news: this can be bought now.");
        }
        var number = phone.number();
        var email = outbox.emails(number) ? ", and one email to the address on your account," : "";
        return "We will send one text to the number ending " + number.substring(number.length() - 2) + email + " when "
                + thing + " can be bought again. Nothing else will be sent.";
    }

    /**
     * The shopper agreed to the "words" of the offer, which are kept with the alert. Asking again for a thing whose
     * alert waits changes nothing.
     */
    @Transactional
    public List<Alert> ask(long customer, Phone phone, long variant, @Nullable String words) {
        var offer = offer(phone, variant);
        if (!offer.equals(words)) {
            throw new Refused("words", "What we would send has changed. Please read it again.");
        }
        var waiting = waiting(customer);
        if (waiting.stream().anyMatch(a -> a.kind().id() == variant)) {
            return waiting;
        }
        if (waiting.size() >= MOST) {
            throw new Refused("variant",
                    MOST + " alerts are waiting, the most there can be. Please stop one in your account first.");
        }
        jdbc.sql("""
                insert into alert_request (customer_id, variant_id, phone, wording)
                values (:customer, :variant, :phone, :wording)
                on conflict (customer_id, variant_id) where sent_at is null and stopped_at is null do nothing
                """)
                .param("customer", customer)
                .param("variant", variant)
                .param("phone", phone.number())
                .param("wording", offer)
                .update();
        events.publishEvent(new Asked(variant));
        return waiting(customer);
    }

    /** No text goes for this thing. What was agreed stays on record. */
    @Transactional
    public List<Alert> stop(long customer, long variant) {
        jdbc.sql("""
                update alert_request set stopped_at = now()
                where customer_id = :customer and variant_id = :variant and sent_at is null and stopped_at is null
                """)
                .param("customer", customer)
                .param("variant", variant)
                .update();
        return waiting(customer);
    }

    @TransactionalEventListener(fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    void on(StockChanged event) {
        send(event.variantId());
    }

    @TransactionalEventListener(fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    void on(Asked event) {
        send(event.variant());
    }

    /** The messages of the alerts of a thing that can be bought again; each alert gets its one message. */
    private void send(long variant) {
        boolean waits = jdbc.sql("""
                select exists (select 1 from alert_request where variant_id = :variant and sent_at is null
                and stopped_at is null)
                """)
                .param("variant", variant).query(Boolean.class).single();
        if (!waits || left(variant) == 0) {
            return;
        }
        var thing = named(variant);
        if (thing.isEmpty()) {
            return;
        }
        // a message that is on its way is marked first, so that no other change sends it again
        var phones = jdbc.sql("""
                update alert_request set sent_at = now()
                where variant_id = :variant and sent_at is null and stopped_at is null
                returning phone
                """)
                .param("variant", variant).query(String.class).list();
        var text = SmsText.BACK_IN_STOCK.with("thing", thing.get());
        var subject = "Back in stock: " + thing.get().replaceFirst(",$", "");
        phones.forEach(phone -> outbox.tell(phone, subject, text, null));
    }

    private int left(long variant) {
        return stock.left(List.of(variant)).getOrDefault(variant, 0);
    }

    /**
     * A thing on sale as a text names it: the product, then its colour when it comes in several, then its size, such
     * as "Everyday shoes, Green, size 8,". Price alerts name it the same way.
     */
    Optional<String> named(long variant) {
        var product = catalogue.productsOf(List.of(variant)).stream().findFirst().flatMap(catalogue::product);
        var kind = product.flatMap(p -> p.variants().stream().filter(v -> v.id() == variant).findFirst());
        if (product.isEmpty() || kind.isEmpty()
                || !onSale(product.get(), kind.get(), prices.now(List.of(variant)).containsKey(variant))) {
            return Optional.empty();
        }
        var p = product.get();
        var v = kind.get();
        var parts = new ArrayList<String>();
        if (!v.colour().isEmpty() && p.activeVariants().stream().map(Product.Variant::colour).distinct().count() > 1) {
            parts.add(v.colour());
        }
        if (!v.size().isEmpty()) {
            parts.add("size " + v.size());
        }
        return Optional.of(parts.isEmpty() ? p.name() : p.name() + ", " + String.join(", ", parts) + ",");
    }

    /** A variant without a price cannot be sold, as in the shop. */
    static boolean onSale(Product product, Product.Variant kind, boolean priced) {
        return product.state() == Product.State.LIVE && kind.active() && priced;
    }
}

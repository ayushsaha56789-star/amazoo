package app.shop.alerts;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import app.shop.catalogue.Catalogue;
import app.shop.catalogue.Product;
import app.shop.catalogue.ProductChanged;
import app.shop.customer.Phone;
import app.shop.messages.Outbox;
import app.shop.messages.SmsText;
import app.shop.platform.Refused;
import app.shop.platform.Rupees;
import app.shop.price.PriceChanged;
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
 * "Tell me when the price comes down": a shopper who signed in says what they would pay for one thing, in whole rupees
 * and without delivery, and agrees to one text about it, and one email when their account has an email address. The
 * message goes out once, as soon as the thing costs that or less and can be bought. Every new price of the thing tries,
 * and so does every change of its stock and of its product, so a message that could not go out with one change goes out
 * with the next.
 */
@Service
public class PriceAlerts {

    /** How many price alerts of one account can wait at the same time. */
    public static final int MOST = 50;

    /**
     * A price alert that waits for its thing: "kind" is the product in one colour and one size, "atMost" what the
     * shopper would pay for it, without delivery, and "now" what it costs now, if the shop gives it a price. "onSale"
     * is false while the shop does not sell it; the alert waits on, in case it comes back.
     */
    public record PriceAlert(Product product, Product.Variant kind, BigDecimal atMost, @Nullable BigDecimal now,
            boolean onSale, Instant asked) {}

    /** A price alert was asked for. If the price came down in the moment between, the text goes now. */
    record Asked(long variant) {}

    private final JdbcClient jdbc;
    private final Catalogue catalogue;
    private final Prices prices;
    private final Stock stock;
    private final Outbox outbox;
    private final Alerts alerts;
    private final ApplicationEventPublisher events;

    PriceAlerts(JdbcClient jdbc, Catalogue catalogue, Prices prices, Stock stock, Outbox outbox, Alerts alerts,
            ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.catalogue = catalogue;
        this.prices = prices;
        this.stock = stock;
        this.outbox = outbox;
        this.alerts = alerts;
        this.events = events;
    }

    /** The price alerts of an account that wait, newest first. */
    public List<PriceAlert> waiting(long customer) {
        record Row(long variant, BigDecimal atMost, Instant asked) {}
        var rows = jdbc.sql("""
                select variant_id, at_most, asked_at from price_alert
                where customer_id = :customer and sent_at is null and stopped_at is null
                order by asked_at desc, id desc
                """)
                .param("customer", customer)
                .query((rs, n) -> new Row(rs.getLong("variant_id"), rs.getBigDecimal("at_most"),
                        rs.getTimestamp("asked_at").toInstant()))
                .list();
        if (rows.isEmpty()) {
            return List.of();
        }
        var variants = rows.stream().map(Row::variant).toList();
        var kinds = new HashMap<Long, Product>();
        catalogue.products(List.copyOf(catalogue.productsOf(variants)))
                .forEach(p -> p.variants().forEach(v -> kinds.put(v.id(), p)));
        var priced = prices.now(variants);
        var waiting = new ArrayList<PriceAlert>();
        for (var row : rows) {
            var product = kinds.get(row.variant());
            if (product != null) {
                var kind = product.variants().stream().filter(v -> v.id() == row.variant()).findFirst().orElseThrow();
                var now = priced.get(row.variant());
                waiting.add(new PriceAlert(product, kind, row.atMost(), now,
                        Alerts.onSale(product, kind, now != null), row.asked()));
            }
        }
        return waiting;
    }

    /**
     * A price alert as the shop keeps it, for the copy of a shopper's data: what it is about ("name" is empty for a
     * product the shop took away), the price asked for and the price then, the words they agreed to, and when it was
     * asked for, sent or stopped.
     */
    public record KeptPriceAlert(String name, String colour, String size, BigDecimal atMost, BigDecimal priceThen,
            String wording, Instant asked, @Nullable Instant sent, @Nullable Instant stopped) {}

    /** Every price alert of an account, oldest first, also those that were sent or stopped. */
    public List<KeptPriceAlert> everyOf(long customer) {
        record Row(long variant, BigDecimal atMost, BigDecimal priceThen, String wording, Instant asked,
                @Nullable Instant sent, @Nullable Instant stopped) {}
        var rows = jdbc.sql("""
                select variant_id, at_most, price_then, wording, asked_at, sent_at, stopped_at from price_alert
                where customer_id = :customer
                order by asked_at, id
                """)
                .param("customer", customer)
                .query((rs, n) -> {
                    var sent = rs.getTimestamp("sent_at");
                    var stopped = rs.getTimestamp("stopped_at");
                    return new Row(rs.getLong("variant_id"), rs.getBigDecimal("at_most"),
                            rs.getBigDecimal("price_then"), rs.getString("wording"),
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
            return new KeptPriceAlert(product == null ? "" : product.name(), kind == null ? "" : kind.colour(),
                    kind == null ? "" : kind.size(), r.atMost(), r.priceThen(), r.wording(), r.asked(), r.sent(),
                    r.stopped());
        }).toList();
    }

    /**
     * What a shopper agrees to, word for word: one text to the number of the account, about one thing on sale, when it
     * costs "atMost" or less without delivery, and one email when the account has an email address. The price asked
     * for is in whole rupees and less than the price now. The address itself is not in the words.
     */
    public String offer(Phone phone, long variant, @Nullable BigDecimal atMost) {
        var thing = alerts.named(variant).orElseThrow(() -> new Refused("variant", "This is not sold any more."));
        var price = checked(variant, atMost);
        var number = phone.number();
        var email = outbox.emails(number) ? ", and one email to the address on your account," : "";
        return "We will send one text to the number ending " + number.substring(number.length() - 2) + email + " when "
                + thing + " costs " + Rupees.of(price) + " or less, without delivery. Nothing else will be sent.";
    }

    /**
     * The shopper agreed to the "words" of the offer, which are kept with the alert. Asking again for the same price
     * changes nothing; another price for a thing whose alert waits stops that alert and starts a new one, with the new
     * words.
     */
    @Transactional
    public List<PriceAlert> ask(long customer, Phone phone, long variant, @Nullable BigDecimal atMost,
            @Nullable String words) {
        var offer = offer(phone, variant, atMost);
        if (!offer.equals(words)) {
            throw new Refused("words", "What we would send has changed. Please read it again.");
        }
        var price = checked(variant, atMost);
        var waiting = waiting(customer);
        var before = waiting.stream().filter(a -> a.kind().id() == variant).findFirst();
        if (before.isPresent() && before.get().atMost().compareTo(price) == 0) {
            return waiting;
        }
        if (before.isEmpty() && waiting.size() >= MOST) {
            throw new Refused("variant",
                    MOST + " price alerts are waiting, the most there can be. Please stop one in your account first.");
        }
        stopWaiting(customer, variant);
        jdbc.sql("""
                insert into price_alert (customer_id, variant_id, phone, at_most, price_then, wording)
                select :customer, :variant, :phone, :atMost, amount, :wording from price where variant_id = :variant
                on conflict (customer_id, variant_id) where sent_at is null and stopped_at is null do nothing
                """)
                .param("customer", customer)
                .param("variant", variant)
                .param("phone", phone.number())
                .param("atMost", price)
                .param("wording", offer)
                .update();
        events.publishEvent(new Asked(variant));
        return waiting(customer);
    }

    /** No text goes for this thing. What was agreed stays on record. */
    @Transactional
    public List<PriceAlert> stop(long customer, long variant) {
        stopWaiting(customer, variant);
        return waiting(customer);
    }

    @TransactionalEventListener(fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    void on(PriceChanged event) {
        send(event.variantId());
    }

    @TransactionalEventListener(fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    void on(StockChanged event) {
        send(event.variantId());
    }

    /** A product that is sold again, or a colour or size of it. */
    @TransactionalEventListener(fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    void on(ProductChanged event) {
        jdbc.sql("""
                select distinct a.variant_id from price_alert a join product_variant v on v.id = a.variant_id
                where v.product_id = :product and a.sent_at is null and a.stopped_at is null
                """)
                .param("product", event.productId()).query(Long.class).list()
                .forEach(this::send);
    }

    @TransactionalEventListener(fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    void on(Asked event) {
        send(event.variant());
    }

    /** Each price alert of a thing that costs what it waits for, or less, gets its one message. */
    private void send(long variant) {
        var price = prices.now(List.of(variant)).get(variant);
        if (price == null) {
            return;
        }
        boolean waits = jdbc.sql("""
                select exists (select 1 from price_alert where variant_id = :variant and sent_at is null
                and stopped_at is null and at_most >= :price)
                """)
                .param("variant", variant).param("price", price).query(Boolean.class).single();
        if (!waits || stock.left(List.of(variant)).getOrDefault(variant, 0) == 0) {
            return;
        }
        var thing = alerts.named(variant);
        if (thing.isEmpty()) {
            return;
        }
        // a message that is on its way is marked first, so that no other change sends it again
        var phones = jdbc.sql("""
                update price_alert set sent_at = now()
                where variant_id = :variant and sent_at is null and stopped_at is null and at_most >= :price
                returning phone
                """)
                .param("variant", variant).param("price", price).query(String.class).list();
        var text = SmsText.PRICE_DOWN.with("thing", thing.get(), "amount", Rupees.of(price));
        var subject = "Price down: " + thing.get().replaceFirst(",$", "");
        phones.forEach(phone -> outbox.tell(phone, subject, text, null));
    }

    private void stopWaiting(long customer, long variant) {
        jdbc.sql("""
                update price_alert set stopped_at = now()
                where customer_id = :customer and variant_id = :variant and sent_at is null and stopped_at is null
                """)
                .param("customer", customer)
                .param("variant", variant)
                .update();
    }

    /** The price asked for: whole rupees, more than nothing, and less than the price now. */
    private BigDecimal checked(long variant, @Nullable BigDecimal atMost) {
        if (atMost == null || atMost.signum() <= 0 || atMost.stripTrailingZeros().scale() > 0) {
            throw new Refused("atMost", "Please say a price in whole rupees, such as 499.");
        }
        var now = prices.now(List.of(variant)).get(variant);
        if (now == null) {
            throw new Refused("variant", "This is not sold any more.");
        }
        if (atMost.compareTo(now) >= 0) {
            throw new Refused("atMost", "It costs " + Rupees.of(now) + " now. Please say a lower price.");
        }
        return atMost.setScale(2, RoundingMode.UNNECESSARY);
    }
}

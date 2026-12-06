package app.shop.orders;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import app.shop.delivery.States;
import app.shop.orders.Orders.Order;
import app.shop.platform.Refused;
import app.shop.platform.Rupees;
import app.shop.settings.Settings;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Invoices. An order gets its invoice when it is packed: the paper goes in the box, and the law asks for it before the
 * things leave. Its number is the next one of the financial year, April to March as the days are in India, with no
 * gaps: AZ/26-27/000001. It names the seller as they were on its day, and each thing with the HSN code and GST rate it
 * had then, so a later change changes no invoice. An order cancelled after packing keeps its invoice, marked cancelled;
 * its number is never used again.
 *
 * <p>Prices include the tax. With a GSTIN the invoice is a tax invoice: the tax in each price is worked out from its
 * rate, as central and state tax when the parcel stays in the seller's state (union territory tax instead of state tax
 * in a union territory without a legislature of its own), and as integrated tax when it goes to another one. Without a
 * GSTIN it is an invoice without tax. Delivery is taxed at the highest rate of the things it brings, as part of their
 * supply.
 */
@Service
public class Invoices {

    /**
     * The start of every invoice number: one to three capital letters or digits, so that a number has at most the 16
     * letters the law allows: ABC/26-27/000001.
     */
    public static final Pattern PREFIX = Pattern.compile("[A-Z0-9]{1,3}");

    /** A GSTIN: the two digits of the state, then 13 capital letters and digits. */
    public static final Pattern GSTIN = Pattern.compile("[0-9]{2}[0-9A-Z]{13}");

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    /** The union territories without a legislature of their own: their half of the tax is UTGST, not SGST. */
    private static final Set<String> TERRITORIES = Set.of("04", "26", "31", "35", "38");

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal TWO = BigDecimal.valueOf(2);

    /** Who sells, as an invoice names them on its day: their name, their address and their GSTIN, which may be empty. */
    public record Seller(String name, String address, String gstin) {

        /** With a GSTIN the seller charges GST, and their invoice is a tax invoice. */
        public boolean registered() {
            return !gstin.isEmpty();
        }
    }

    /** An order's invoice: its number, when it was made, the seller on that day, and when it was cancelled, if it was. */
    public record Invoice(long orderId, String number, Instant issuedAt, Seller seller, @Nullable Instant cancelledAt) {

        /** A tax invoice, with the GST in each price. */
        public boolean taxed() {
            return seller.registered();
        }

        /** The number as a file may be named: AZ-26-27-000001. */
        public String fileName() {
            return number.replace('/', '-');
        }
    }

    /**
     * How the tax is split: not at all, as the seller has no GSTIN; into central and state tax, or central and union
     * territory tax, when the parcel stays in the seller's state; or as integrated tax when it goes to another one.
     */
    public enum Split {
        NONE, STATE, TERRITORY, INTEGRATED;

        /** The names of the two halves, or of the one integrated tax; none without tax. */
        public List<String> taxes() {
            return switch (this) {
                case NONE -> List.of();
                case STATE -> List.of("CGST", "SGST");
                case TERRITORY -> List.of("CGST", "UTGST");
                case INTEGRATED -> List.of("IGST");
            };
        }
    }

    /**
     * One row of an invoice: a thing of the order, or the delivery. "each" and "amount" are with the tax, as the shopper
     * paid them; "taxable" is the amount without it. "rate" is the GST rate in percent, null without tax; "central" and
     * "state" are the two halves of the tax within a state, "integrated" the tax for another state.
     */
    public record Row(String name, String detail, String hsn, int quantity, BigDecimal each, BigDecimal amount,
            @Nullable BigDecimal rate, BigDecimal taxable, BigDecimal central, BigDecimal state, BigDecimal integrated) {}

    /** The sums of the rows. "amount" is what the order costs: its total. */
    public record Totals(BigDecimal taxable, BigDecimal central, BigDecimal state, BigDecimal integrated,
            BigDecimal amount) {}

    /**
     * All an invoice says: the invoice, its order, how the tax is split, the place of supply as "Karnataka (29)", its
     * rows, the things first and then the delivery, and their sums.
     */
    public record Bill(Invoice invoice, Order order, Split split, String placeOfSupply, List<Row> rows, Totals totals) {}

    /** The HSN code and GST rate a thing had when its order was packed. */
    record Tax(String hsn, @Nullable BigDecimal rate) {}

    private final JdbcClient jdbc;
    private final Settings settings;
    private final Clock clock;

    Invoices(JdbcClient jdbc, Settings settings, Clock clock) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.clock = clock;
    }

    /** The invoice of an order, when it has one. */
    public Optional<Invoice> of(long orderId) {
        return Optional.ofNullable(of(List.of(orderId)).get(orderId));
    }

    /** The invoices of these orders, by order; those without one are left out. */
    public Map<Long, Invoice> of(Collection<Long> orderIds) {
        var found = new HashMap<Long, Invoice>();
        if (orderIds.isEmpty()) {
            return found;
        }
        jdbc.sql("""
                select order_id, number, issued_at, seller_name, seller_address, seller_gstin, cancelled_at
                from invoice where order_id in (:ids)
                """)
                .param("ids", orderIds)
                .query(rs -> {
                    var cancelled = rs.getTimestamp("cancelled_at");
                    found.put(rs.getLong("order_id"), new Invoice(rs.getLong("order_id"), rs.getString("number"),
                            rs.getTimestamp("issued_at").toInstant(),
                            new Seller(rs.getString("seller_name"), rs.getString("seller_address"),
                                    rs.getString("seller_gstin")),
                            cancelled == null ? null : cancelled.toInstant()));
                });
        return found;
    }

    /** All the invoice of this order says, or empty while it has none: it gets one when it is packed. */
    public Optional<Bill> bill(Order order) {
        return of(order.id()).map(invoice -> bill(invoice, order));
    }

    /** The seller as the next invoice names them: the name they are registered under, or else the shop's. */
    public Seller seller() {
        var s = settings.seller();
        return new Seller(s.legalName().isEmpty() ? settings.shopName() : s.legalName(), s.address(), s.gstin());
    }

    /** The financial year of a moment, as an invoice number says it: 26-27 from April 2026 to March 2027. */
    public static String year(Instant at) {
        var day = LocalDate.ofInstant(at, INDIA);
        int start = day.getMonthValue() >= 4 ? day.getYear() : day.getYear() - 1;
        return String.format(Locale.ROOT, "%02d-%02d", start % 100, (start + 1) % 100);
    }

    /**
     * Makes the invoice of an order as it is packed, in the packing's transaction, so that a packing that fails takes
     * no number. With a GSTIN, a thing without a GST rate is refused: no tax invoice may lack it. Made once: asked for
     * again, it does nothing.
     */
    void issue(long orderId) {
        boolean made = jdbc.sql("select exists (select 1 from invoice where order_id = :order)")
                .param("order", orderId).query(Boolean.class).single();
        if (made) {
            return;
        }
        jdbc.sql("""
                update order_item i set hsn = p.hsn, gst_rate = p.gst_rate
                from product_variant v join product p on p.id = v.product_id
                where i.order_id = :order and v.id = i.variant_id
                """)
                .param("order", orderId)
                .update();
        var seller = seller();
        if (seller.registered()) {
            var untaxed = jdbc.sql("""
                    select name from order_item where order_id = :order and gst_rate is null order by position limit 1
                    """)
                    .param("order", orderId).query(String.class).optional();
            if (untaxed.isPresent()) {
                throw new Refused("step", untaxed.get() + " has no GST rate yet, so its invoice cannot be made. Please"
                        + " ask the owner to add the GST rate to the product, then pack the order.");
            }
        }
        var now = clock.instant();
        var year = year(now);
        int serial = jdbc.sql("""
                insert into invoice_year (year, last) values (:year, 1)
                on conflict (year) do update set last = invoice_year.last + 1
                returning last
                """)
                .param("year", year).query(Integer.class).single();
        jdbc.sql("""
                insert into invoice (order_id, number, year, serial, issued_at, seller_name, seller_address, seller_gstin)
                values (:order, :number, :year, :serial, :at, :name, :address, :gstin)
                """)
                .param("order", orderId)
                .param("number", settings.invoicePrefix() + "/" + year + "/" + String.format(Locale.ROOT, "%06d", serial))
                .param("year", year)
                .param("serial", serial)
                .param("at", Timestamp.from(now))
                .param("name", seller.name())
                .param("address", seller.address())
                .param("gstin", seller.gstin())
                .update();
    }

    /** The invoice of an order cancelled after packing stays, marked cancelled, in the cancelling's transaction. */
    void cancel(long orderId) {
        jdbc.sql("update invoice set cancelled_at = :at where order_id = :order and cancelled_at is null")
                .param("at", Timestamp.from(clock.instant()))
                .param("order", orderId)
                .update();
    }

    private Bill bill(Invoice invoice, Order order) {
        var taxes = taxes(order.id());
        var split = splitFor(invoice.seller(), order);
        var rows = new ArrayList<Row>();
        for (int i = 0; i < order.lines().size(); i++) {
            var line = order.lines().get(i);
            var tax = tax(taxes, i);
            var amount = line.paid(line.quantity());
            rows.add(row(split, line.name(), detail(line, line.quantity(), order.coupon()), tax.hsn(), line.quantity(),
                    line.price(), amount, tax.rate()));
        }
        if (order.delivery().signum() > 0) {
            rows.add(row(split, "Delivery", "", "", 1, order.delivery(), order.delivery(), highest(taxes)));
        }
        return new Bill(invoice, order, split, placeOfSupply(order), List.copyOf(rows), totals(rows));
    }

    /** The HSN code and GST rate of each thing of an order, in its order, as they were when its invoice was made. */
    List<Tax> taxes(long orderId) {
        return jdbc.sql("select hsn, gst_rate from order_item where order_id = :order order by position")
                .param("order", orderId)
                .query((rs, n) -> new Tax(rs.getString("hsn"), rs.getBigDecimal("gst_rate")))
                .list();
    }

    /** The tax of the thing at this place of an order. */
    static Tax tax(List<Tax> taxes, int position) {
        return position < taxes.size() ? taxes.get(position) : new Tax("", null);
    }

    /**
     * The highest GST rate of the things of an order, at which its delivery is taxed as part of their supply; null when
     * none has one.
     */
    static @Nullable BigDecimal highest(List<Tax> taxes) {
        @Nullable BigDecimal highest = null;
        for (var tax : taxes) {
            if (tax.rate() != null && (highest == null || tax.rate().compareTo(highest) > 0)) {
                highest = tax.rate();
            }
        }
        return highest;
    }

    /** A thing's colour and size, as "Red, M"; empty when it has neither. */
    static String detail(Orders.Line line) {
        return String.join(", ", Stream.of(line.colour(), line.size()).filter(s -> !s.isEmpty()).toList());
    }

    /**
     * A thing's colour and size, and what the coupon of the order took off "count" of them, when it took something:
     * "Red, M · ₹50 off with the coupon DIWALI10".
     */
    static String detail(Orders.Line line, int count, @Nullable String coupon) {
        var plain = detail(line);
        var off = line.off(count);
        if (coupon == null || off.signum() == 0) {
            return plain;
        }
        var saying = Rupees.of(off) + " off with the coupon " + coupon;
        return plain.isEmpty() ? saying : plain + " · " + saying;
    }

    /** How the tax of an order from this seller is split, by the state its parcel goes to. */
    static Split splitFor(Seller seller, Order order) {
        return split(seller, States.gstCode(order.address().state()).orElse(null));
    }

    /** Where an order's parcel goes, as a paper of tax names it: "Karnataka (29)". */
    static String placeOfSupply(Order order) {
        var state = order.address().state();
        return States.gstCode(state).map(c -> state + " (" + c + ")").orElse(state);
    }

    /** The sums of these rows. */
    static Totals totals(List<Row> rows) {
        return new Totals(sum(rows, Row::taxable), sum(rows, Row::central), sum(rows, Row::state),
                sum(rows, Row::integrated), sum(rows, Row::amount));
    }

    /** How the tax of a parcel from this seller to a state with this GST code is split. */
    static Split split(Seller seller, @Nullable String to) {
        if (!seller.registered()) {
            return Split.NONE;
        }
        var from = seller.gstin().substring(0, 2);
        if (!from.equals(to)) {
            return Split.INTEGRATED;
        }
        return TERRITORIES.contains(from) ? Split.TERRITORY : Split.STATE;
    }

    /**
     * A row, with the tax in its amount worked out from its rate: the amount holds the tax, so the tax is
     * amount × rate / (100 + rate). Within a state each half is rounded to the paisa and both are the same.
     */
    static Row row(Split split, String name, String detail, String hsn, int quantity, BigDecimal each,
            BigDecimal amount, @Nullable BigDecimal rate) {
        var zero = BigDecimal.ZERO.setScale(2);
        if (split == Split.NONE || rate == null) {
            return new Row(name, detail, hsn, quantity, each, amount, split == Split.NONE ? null : rate, amount, zero,
                    zero, zero);
        }
        if (split == Split.INTEGRATED) {
            var tax = amount.multiply(rate).divide(HUNDRED.add(rate), 2, RoundingMode.HALF_UP);
            return new Row(name, detail, hsn, quantity, each, amount, rate, amount.subtract(tax), zero, zero, tax);
        }
        var half = amount.multiply(rate).divide(HUNDRED.add(rate).multiply(TWO), 2, RoundingMode.HALF_UP);
        return new Row(name, detail, hsn, quantity, each, amount, rate, amount.subtract(half.multiply(TWO)), half, half,
                zero);
    }

    private static BigDecimal sum(List<Row> rows, Function<Row, BigDecimal> part) {
        return rows.stream().map(part).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
    }
}

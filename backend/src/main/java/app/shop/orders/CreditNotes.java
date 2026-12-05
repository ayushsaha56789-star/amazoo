package app.shop.orders;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import app.shop.orders.Invoices.Invoice;
import app.shop.orders.Invoices.Row;
import app.shop.orders.Invoices.Seller;
import app.shop.orders.Invoices.Split;
import app.shop.orders.Invoices.Totals;
import app.shop.orders.Orders.Order;
import app.shop.orders.Returns.Return;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Credit notes. When the money of a return is sent, the return gets a credit note in the same transaction: the paper
 * that lowers its order's invoice by what came back, as section 34 of the CGST Act and its rule 53 ask. Its number is
 * the next one of the financial year in a series of its own, with no gaps: CN/26-27/000001. It names the seller as they
 * were on its day, and lists what came back as the invoice listed it: each thing at the price paid, with the HSN code
 * and GST rate it had when the order was packed, and the delivery charge when it was given back too, taxed as the
 * invoice taxed it. An order without an invoice gets no credit note: there is nothing to lower.
 */
@Service
public class CreditNotes {

    /** The start of every credit note number. An invoice number may not start with it. */
    public static final String PREFIX = "CN";

    /** A return's credit note: its number, when it was made, and the seller on that day. */
    public record CreditNote(long returnId, long orderId, String number, Instant issuedAt, Seller seller) {

        /** The number as a file may be named: CN-26-27-000001. */
        public String fileName() {
            return number.replace('/', '-');
        }
    }

    /**
     * All a credit note says: the note, the invoice it lowers, the return and its order, how the tax is split (as on the
     * invoice), the place of supply as "Karnataka (29)", its rows, the things that came back first and then the
     * delivery, and their sums. "totals.amount" is all the money that went back.
     */
    public record Note(CreditNote note, Invoice invoice, Return back, Order order, Split split, String placeOfSupply,
            List<Row> rows, Totals totals) {

        /** How many of the rows are things; the delivery comes after them. */
        public int things() {
            return back.items().size();
        }
    }

    private final JdbcClient jdbc;
    private final Invoices invoices;
    private final Clock clock;

    CreditNotes(JdbcClient jdbc, Invoices invoices, Clock clock) {
        this.jdbc = jdbc;
        this.invoices = invoices;
        this.clock = clock;
    }

    /** The credit note of a return, when it has one. */
    public Optional<CreditNote> of(long returnId) {
        return Optional.ofNullable(of(List.of(returnId)).get(returnId));
    }

    /** The credit notes of these returns, by return; those without one are left out. */
    public Map<Long, CreditNote> of(Collection<Long> returnIds) {
        var found = new HashMap<Long, CreditNote>();
        if (returnIds.isEmpty()) {
            return found;
        }
        jdbc.sql("""
                select return_id, order_id, number, issued_at, seller_name, seller_address, seller_gstin
                from credit_note where return_id in (:ids)
                """)
                .param("ids", returnIds)
                .query(rs -> {
                    found.put(rs.getLong("return_id"), new CreditNote(rs.getLong("return_id"), rs.getLong("order_id"),
                            rs.getString("number"), rs.getTimestamp("issued_at").toInstant(),
                            new Seller(rs.getString("seller_name"), rs.getString("seller_address"),
                                    rs.getString("seller_gstin"))));
                });
        return found;
    }

    /** All the credit note of this return says, or empty while it has none: it gets one when its money is sent. */
    public Optional<Note> note(Return back, Order order) {
        return of(back.id())
                .flatMap(note -> invoices.of(order.id()).map(invoice -> note(note, invoice, back, order)));
    }

    /**
     * Makes the credit note of a return as its money is sent, in the same transaction, so that a refund that fails takes
     * no number. Made once: asked for again, it does nothing. Whatever closes a return as refunded calls it.
     */
    void issue(Return back, Order order) {
        boolean made = jdbc.sql("select exists (select 1 from credit_note where return_id = :id)")
                .param("id", back.id()).query(Boolean.class).single();
        if (made || invoices.of(order.id()).isEmpty()) {
            return;
        }
        var seller = invoices.seller();
        var now = clock.instant();
        var year = Invoices.year(now);
        int serial = jdbc.sql("""
                insert into credit_note_year (year, last) values (:year, 1)
                on conflict (year) do update set last = credit_note_year.last + 1
                returning last
                """)
                .param("year", year).query(Integer.class).single();
        jdbc.sql("""
                insert into credit_note (return_id, order_id, number, year, serial, issued_at, seller_name,
                                         seller_address, seller_gstin)
                values (:return, :order, :number, :year, :serial, :at, :name, :address, :gstin)
                """)
                .param("return", back.id())
                .param("order", order.id())
                .param("number", PREFIX + "/" + year + "/" + String.format(Locale.ROOT, "%06d", serial))
                .param("year", year)
                .param("serial", serial)
                .param("at", Timestamp.from(now))
                .param("name", seller.name())
                .param("address", seller.address())
                .param("gstin", seller.gstin())
                .update();
    }

    /**
     * The rows of a credit note. The tax is split as on the invoice, from the seller that made it: what was sold
     * without tax comes back without tax, whatever the seller has since.
     */
    private Note note(CreditNote note, Invoice invoice, Return back, Order order) {
        var taxes = invoices.taxes(order.id());
        var split = Invoices.splitFor(invoice.seller(), order);
        var rows = new ArrayList<Row>();
        for (var item : back.items()) {
            var line = order.lines().get(item.position());
            var tax = Invoices.tax(taxes, item.position());
            var amount = line.price().multiply(BigDecimal.valueOf(item.quantity()));
            rows.add(Invoices.row(split, line.name(), Invoices.detail(line), tax.hsn(), item.quantity(), line.price(),
                    amount, tax.rate()));
        }
        if (back.delivery().signum() > 0) {
            rows.add(Invoices.row(split, "Delivery", "", "", 1, back.delivery(), back.delivery(),
                    Invoices.highest(taxes)));
        }
        return new Note(note, invoice, back, order, split, Invoices.placeOfSupply(order), List.copyOf(rows),
                Invoices.totals(rows));
    }
}

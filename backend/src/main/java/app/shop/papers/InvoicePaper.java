package app.shop.papers;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import app.shop.orders.CreditNotes.Note;
import app.shop.orders.Invoices.Bill;
import app.shop.orders.Invoices.Row;
import app.shop.orders.Invoices.Seller;
import app.shop.orders.Invoices.Split;
import app.shop.orders.Invoices.Totals;
import app.shop.orders.Orders.Order;
import app.shop.orders.Orders.Pay;
import app.shop.platform.Rupees;

import org.jspecify.annotations.Nullable;

/**
 * An invoice or a credit note on A4 pages. At the top the shop and the seller, their names as large as each other, and
 * the number and the days; then whom it is for, the place of supply and the other facts of it; then a row for each
 * thing and one for the delivery, with the tax of each; then the sums and the total in words. A long one goes on over
 * more pages, each with the heads of the columns again and its number at the foot.
 */
final class InvoicePaper {

    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.ENGLISH);

    private static final float MARGIN = 36;
    private static final float GREY = 0.38f;
    private static final float NAMES = 18;
    private static final float CELL = 8.5f;
    private static final float LINE = 10.5f;
    private static final float PAD = 4;
    /** Nothing is written below this, so that the number of the page has its room. */
    private static final float FOOT = MARGIN + 18;

    /** A column of the table: its head, how wide it is, and what it says for a row; numbers end at its right. */
    private record Column(String head, float width, boolean number, Function<Numbered, String> cell) {}

    /** A row and its place in the list; the delivery has none. */
    private record Numbered(int place, Row row) {}

    /** A fact of a paper, as "Invoice number" and "AZ/26-27/000001". */
    record Fact(String name, String value) {}

    /** A word in red under the facts, such as CANCELLED, and the words under it. */
    record Stamp(String word, String under) {}

    /**
     * What a paper says, in the words of its layout: its title and number; the seller as it names them; the order,
     * whose address it is for, under the words "to"; the facts under its title and those beside the address; its rows,
     * of which the first "things" are numbered; their sums; and the notes at its foot.
     */
    record Doc(String title, String number, Seller seller, Order order, Split split, List<Fact> facts,
            @Nullable Stamp stamp, String to, List<Fact> beside, List<Row> rows, int things, Totals totals,
            List<String> notes) {

        /** With the GST in each price: in its columns and its sums. */
        boolean taxed() {
            return split != Split.NONE;
        }
    }

    private final Sheet sheet;
    private final Doc doc;
    private final String shop;
    private final float left = MARGIN;
    private final float right;
    private final List<Column> columns;
    private float y;

    InvoicePaper(Sheet sheet, Doc doc, String shop) {
        this.sheet = sheet;
        this.doc = doc;
        this.shop = shop;
        this.right = sheet.width() - MARGIN;
        this.columns = columns(doc.split(), right - left);
    }

    /**
     * What an invoice says. Cancelled, it has the stamp, and a note that says why nothing is to be paid, or that the
     * money paid online goes back.
     */
    static Doc of(Bill bill) {
        var invoice = bill.invoice();
        var order = bill.order();
        var placed = order.confirmedAt() == null ? order.placedAt() : order.confirmedAt();
        var facts = List.of(new Fact("Invoice number", invoice.number()),
                new Fact("Invoice date", day(invoice.issuedAt())), new Fact("Order number", order.shown()),
                new Fact("Order date", day(placed)));
        var beside = new ArrayList<Fact>();
        beside.add(new Fact("Place of supply", bill.placeOfSupply()));
        beside.add(new Fact("Paid by", order.pay() == Pay.ONLINE ? "Online payment" : "Cash on delivery"));
        if (invoice.taxed()) {
            beside.add(new Fact("Tax payable on reverse charge", "No"));
        }
        var notes = new ArrayList<String>();
        var cancelled = invoice.cancelledAt();
        if (cancelled != null) {
            notes.add("This invoice was cancelled on " + day(cancelled) + (order.status().undelivered()
                    ? ": the parcel was not delivered and came back to the shop"
                    : ": the order was cancelled before it left the shop")
                    + (order.paid() ? ", and the money paid for it goes back to how it was paid."
                            : ", and nothing is to be paid."));
        }
        if (order.coupon() != null) {
            notes.add("The coupon " + order.coupon() + " took " + Rupees.of(order.discount())
                    + " off the things; each amount is after its part of it.");
        }
        if (invoice.taxed()) {
            notes.add("The prices include GST.");
        }
        notes.add("This invoice is made by computer and needs no signature.");
        return new Doc(title(bill), invoice.number(), invoice.seller(), order, bill.split(), facts,
                cancelled == null ? null : new Stamp("CANCELLED", "on " + day(cancelled)), "Billed and delivered to",
                List.copyOf(beside), bill.rows(), order.lines().size(), bill.totals(), List.copyOf(notes));
    }

    /**
     * What a credit note says: the invoice it lowers, with its number and day, as the law asks, and the things that came
     * back taxed as the invoice taxed them.
     */
    static Doc of(Note note) {
        var credit = note.note();
        var invoice = note.invoice();
        var order = note.order();
        var facts = List.of(new Fact("Credit note number", credit.number()),
                new Fact("Credit note date", day(credit.issuedAt())), new Fact("Invoice number", invoice.number()),
                new Fact("Invoice date", day(invoice.issuedAt())), new Fact("Order number", order.shown()));
        var beside = List.of(new Fact("Place of supply", note.placeOfSupply()), new Fact("Reason", "Goods returned"));
        var notes = new ArrayList<String>();
        notes.add("This credit note lowers invoice " + invoice.number() + " by the things that came back"
                + (note.back().delivery().signum() > 0 ? " and the delivery charge given back with them." : "."));
        if (order.coupon() != null) {
            notes.add("The order had the coupon " + order.coupon()
                    + ": each amount is what was paid for the things, after their part of it.");
        }
        if (note.split() != Split.NONE) {
            notes.add("The prices include GST.");
        }
        notes.add("This credit note is made by computer and needs no signature.");
        return new Doc("Credit note", credit.number(), credit.seller(), order, note.split(), facts, null, "Issued to",
                beside, note.rows(), note.things(), note.totals(), List.copyOf(notes));
    }

    void write() throws IOException {
        sheet.page();
        y = sheet.height() - MARGIN;
        head();
        parties();
        table();
        sums();
        numbers();
    }

    /** "Tax invoice", or "Invoice" when the seller has no GSTIN. */
    private static String title(Bill bill) {
        return bill.invoice().taxed() ? "Tax invoice" : "Invoice";
    }

    static String day(Instant at) {
        return DAY.format(LocalDate.ofInstant(at, INDIA));
    }

    /** 1,234.50 and 49.00: always with the paise, as the columns of an invoice have them. */
    static String money(BigDecimal amount) {
        var shown = Rupees.of(amount).substring(1);
        return shown.contains(".") ? shown : shown + ".00";
    }

    /** 18% and 2.5%. */
    static String rate(@Nullable BigDecimal rate) {
        return rate == null ? "" : rate.stripTrailingZeros().toPlainString() + "%";
    }

    private void head() throws IOException {
        var seller = doc.seller();
        float top = y;

        // the shop and the seller, as large as each other
        float at = top - NAMES;
        sheet.text(sheet.bold, NAMES, left, at, shop);
        at -= 15;
        grey(7.5f, left, at, "Sold by");
        for (var line : sheet.wrap(sheet.bold, NAMES, seller.name(), 300)) {
            at -= NAMES + 3;
            sheet.text(sheet.bold, NAMES, left, at, line);
        }
        for (var line : sheet.wrap(sheet.regular, 9, seller.address(), 300)) {
            at -= 12;
            sheet.text(sheet.regular, 9, left, at, line);
        }
        if (seller.registered()) {
            at -= 12;
            sheet.text(sheet.regular, 9, left, at, "GSTIN " + seller.gstin());
        }

        // what it is, and its number and days
        float side = top - 16;
        sheet.right(sheet.bold, 16, right, side, doc.title());
        side -= 6;
        for (var fact : doc.facts()) {
            side -= 13;
            grey(8.5f, right - 175, side, fact.name());
            sheet.right(sheet.regular, 9, right, side, fact.value());
        }
        var stamp = doc.stamp();
        if (stamp != null) {
            side -= 20;
            sheet.ink(0.75f, 0.08f, 0.08f);
            sheet.right(sheet.bold, 14, right, side, stamp.word());
            side -= 12;
            sheet.right(sheet.regular, 8.5f, right, side, stamp.under());
            sheet.ink(0);
        }
        y = Math.min(at, side) - 12;
        sheet.line(left, y, right, y, 0.8f, 0);
    }

    private void parties() throws IOException {
        var order = doc.order();
        var a = order.address();
        float top = y - 4;

        float at = top - 10;
        grey(7.5f, left, at, doc.to());
        at -= 13;
        for (var line : sheet.wrap(sheet.bold, 10, a.name(), 250)) {
            sheet.text(sheet.bold, 10, left, at, line);
            at -= 12;
        }
        var place = new ArrayList<String>();
        place.add(a.house());
        if (!a.area().isEmpty()) {
            place.add(a.area());
        }
        place.add(a.city());
        place.add(a.state() + " " + a.pin());
        place.add("Phone " + phone(order.phone()));
        for (var part : place) {
            for (var line : sheet.wrap(sheet.regular, 9, part, 250)) {
                sheet.text(sheet.regular, 9, left, at, line);
                at -= 12;
            }
        }

        float x = left + 290;
        float side = top - 10;
        for (var fact : doc.beside()) {
            grey(7.5f, x, side, fact.name());
            side -= 13;
            sheet.text(sheet.regular, 9.5f, x, side, fact.value());
            side -= 17;
        }
        y = Math.min(at, side) - 4;
    }

    /** The things come first, numbered, and the delivery after them. */
    private void table() throws IOException {
        heads();
        var rows = doc.rows();
        int things = doc.things();
        for (int i = 0; i < rows.size(); i++) {
            row(new Numbered(i < things ? i + 1 : 0, rows.get(i)));
        }
    }

    private void heads() throws IOException {
        float tallest = 0;
        var wrapped = new ArrayList<List<String>>();
        for (var c : columns) {
            var lines = sheet.wrap(sheet.bold, 7.5f, c.head(), c.width() - 2 * PAD);
            wrapped.add(lines);
            tallest = Math.max(tallest, lines.size());
        }
        float h = tallest * 9 + 2 * PAD;
        sheet.fill(left, y - h, right - left, h, 0.9f);
        float x = left;
        for (int i = 0; i < columns.size(); i++) {
            var c = columns.get(i);
            float at = y - PAD - 7;
            for (var line : wrapped.get(i)) {
                if (c.number()) {
                    sheet.right(sheet.bold, 7.5f, x + c.width() - PAD, at, line);
                } else {
                    sheet.text(sheet.bold, 7.5f, x + PAD, at, line);
                }
                at -= 9;
            }
            x += c.width();
        }
        y -= h;
    }

    private void row(Numbered n) throws IOException {
        var thing = columns.get(1);
        var names = sheet.wrap(sheet.regular, CELL, n.row().name(), thing.width() - 2 * PAD);
        var details = sheet.wrap(sheet.regular, 7.5f, n.row().detail(), thing.width() - 2 * PAD);
        float h = (names.size() + details.size()) * LINE + 2 * PAD;
        if (y - h < FOOT) {
            more();
        }
        float x = left;
        float first = y - PAD - CELL;
        for (int i = 0; i < columns.size(); i++) {
            var c = columns.get(i);
            if (i == 1) {
                float at = first;
                for (var line : names) {
                    sheet.text(sheet.regular, CELL, x + PAD, at, line);
                    at -= LINE;
                }
                for (var line : details) {
                    grey(7.5f, x + PAD, at, line);
                    at -= LINE;
                }
            } else if (c.number()) {
                sheet.right(sheet.regular, CELL, x + c.width() - PAD, first, c.cell().apply(n));
            } else {
                sheet.text(sheet.regular, CELL, x + PAD, first, c.cell().apply(n));
            }
            x += c.width();
        }
        y -= h;
        sheet.line(left, y, right, y, 0.4f, 0.75f);
    }

    /** The sums, the total in words and the notes, on a new page when they do not fit on this one. */
    private void sums() throws IOException {
        var t = doc.totals();
        var lines = new ArrayList<List<String>>();
        var taxes = doc.split().taxes();
        if (doc.taxed()) {
            lines.add(List.of("Taxable value", money(t.taxable())));
            if (doc.split() == Split.INTEGRATED) {
                lines.add(List.of(taxes.get(0), money(t.integrated())));
            } else {
                lines.add(List.of(taxes.get(0), money(t.central())));
                lines.add(List.of(taxes.get(1), money(t.state())));
            }
        }
        var words = sheet.wrap(sheet.regular, 9, Words.rupees(t.amount()), right - left);
        var notes = notes();
        float needed = lines.size() * 14 + 30 + 16 + words.size() * 12 + 10 + notes.size() * 11;
        if (y - needed < FOOT) {
            more();
        }
        float labels = right - 210;
        y -= 6;
        for (var line : lines) {
            y -= 14;
            grey(9, labels, y, line.get(0));
            sheet.right(sheet.regular, 9, right - PAD, y, line.get(1));
        }
        y -= 8;
        sheet.line(labels, y, right, y, 0.8f, 0);
        y -= 18;
        sheet.text(sheet.bold, 11, labels, y, "Total");
        sheet.right(sheet.bold, 12, right - PAD, y, "₹" + money(t.amount()));
        y -= 22;
        grey(7.5f, left, y, "Amount in words");
        for (var line : words) {
            y -= 12;
            sheet.text(sheet.regular, 9, left, y, line);
        }
        y -= 10;
        for (var note : notes) {
            y -= 11;
            grey(8, left, y, note);
        }
    }

    private List<String> notes() throws IOException {
        var wrapped = new ArrayList<String>();
        for (var note : doc.notes()) {
            wrapped.addAll(sheet.wrap(sheet.regular, 8, note, right - left));
        }
        return wrapped;
    }

    /** The next page, with what it continues and the heads of the columns again. */
    private void more() throws IOException {
        sheet.page();
        y = sheet.height() - MARGIN;
        grey(8, left, y - 8, shop + " · " + doc.title() + " " + doc.number() + " · Order " + doc.order().shown()
                + ", continued");
        y -= 18;
        heads();
    }

    /** "Page 1 of 2" at the foot of each page, once there is more than one. */
    private void numbers() throws IOException {
        int pages = sheet.pages();
        if (pages < 2) {
            return;
        }
        for (int i = 0; i < pages; i++) {
            sheet.again(i);
            sheet.ink(GREY);
            sheet.right(sheet.regular, 8, right, MARGIN - 8, "Page " + (i + 1) + " of " + pages);
            sheet.ink(0);
        }
    }

    private void grey(float points, float x, float at, String text) throws IOException {
        sheet.ink(GREY);
        sheet.text(sheet.regular, points, x, at, text);
        sheet.ink(0);
    }

    /** +91 98765 43210. */
    static String phone(String phone) {
        var digits = phone.startsWith("+91") ? phone.substring(3) : phone;
        return digits.length() == 10 ? "+91 " + digits.substring(0, 5) + " " + digits.substring(5) : phone;
    }

    /** The columns for this split of the tax, the thing taking the room the others leave. */
    private static List<Column> columns(Split split, float width) {
        var fixed = new ArrayList<Column>();
        Function<Numbered, String> place = n -> n.place() == 0 ? "" : Integer.toString(n.place());
        Function<Numbered, String> hsn = n -> n.row().hsn();
        Function<Numbered, String> quantity = n -> Integer.toString(n.row().quantity());
        Function<Numbered, String> each = n -> money(n.row().each());
        Function<Numbered, String> taxable = n -> money(n.row().taxable());
        Function<Numbered, String> rate = n -> rate(n.row().rate());
        Function<Numbered, String> amount = n -> money(n.row().amount());
        var taxes = split.taxes();
        switch (split) {
            case NONE -> {
                fixed.add(new Column("Qty", 34, true, quantity));
                fixed.add(new Column("Price each (₹)", 80, true, each));
                fixed.add(new Column("Amount (₹)", 86, true, amount));
            }
            case STATE, TERRITORY -> {
                fixed.add(new Column("HSN", 44, false, hsn));
                fixed.add(new Column("Qty", 26, true, quantity));
                fixed.add(new Column("Price each (₹)", 54, true, each));
                fixed.add(new Column("Taxable value (₹)", 58, true, taxable));
                fixed.add(new Column("GST rate", 32, true, rate));
                fixed.add(new Column(taxes.get(0) + " (₹)", 50, true, n -> money(n.row().central())));
                fixed.add(new Column(taxes.get(1) + " (₹)", 50, true, n -> money(n.row().state())));
                fixed.add(new Column("Amount (₹)", 58, true, amount));
            }
            case INTEGRATED -> {
                fixed.add(new Column("HSN", 44, false, hsn));
                fixed.add(new Column("Qty", 28, true, quantity));
                fixed.add(new Column("Price each (₹)", 58, true, each));
                fixed.add(new Column("Taxable value (₹)", 64, true, taxable));
                fixed.add(new Column("GST rate", 34, true, rate));
                fixed.add(new Column(taxes.get(0) + " (₹)", 58, true, n -> money(n.row().integrated())));
                fixed.add(new Column("Amount (₹)", 64, true, amount));
            }
        }
        float used = 18;
        for (var c : fixed) {
            used += c.width();
        }
        var all = new ArrayList<Column>();
        all.add(new Column("#", 18, false, place));
        all.add(new Column("Thing", width - used, false, n -> n.row().name()));
        all.addAll(fixed);
        return all;
    }
}

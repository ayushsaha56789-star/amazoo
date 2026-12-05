package app.shop.papers;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import app.shop.orders.Invoices.Invoice;
import app.shop.orders.Orders.Order;
import app.shop.orders.Orders.Status;
import app.shop.platform.Rupees;

/**
 * The label on a parcel, 4 by 6 inches: the shop and "Cash on delivery" at the top, or "Prepaid" when the order was paid
 * online; who takes it, where, with the PIN code large and the phone; the cash to collect in a box, or that there is
 * nothing to collect; the order and its invoice; and at the foot where the parcel goes back when it cannot be delivered.
 */
final class LabelPaper {

    /** 4 by 6 inches, in points. */
    static final float WIDTH = 4 * 72;
    static final float HEIGHT = 6 * 72;

    private static final float MARGIN = 14;
    private static final float GREY = 0.38f;

    private final Sheet sheet;
    private final Order order;
    private final Invoice invoice;
    private final String shop;
    private final String returnAddress;
    private final float left = MARGIN;
    private final float right = WIDTH - MARGIN;

    LabelPaper(Sheet sheet, Order order, Invoice invoice, String shop, String returnAddress) {
        this.sheet = sheet;
        this.order = order;
        this.invoice = invoice;
        this.shop = shop;
        this.returnAddress = returnAddress;
    }

    void write() throws IOException {
        sheet.page();
        float y = HEIGHT - MARGIN;

        // the shop, and how the parcel is paid
        sheet.text(sheet.bold, 15, left, y - 14, shop);
        var paid = order.paid() ? "PREPAID" : "CASH ON DELIVERY";
        float band = sheet.width(sheet.bold, 8.5f, paid) + 12;
        sheet.fill(right - band, y - 18, band, 16, 0);
        sheet.ink(1);
        sheet.text(sheet.bold, 8.5f, right - band + 6, y - 13, paid);
        sheet.ink(0);
        y -= 25;
        sheet.line(left, y, right, y, 1.2f, 0);

        // who takes it, and where
        var a = order.address();
        y -= 13;
        grey(8, y, "Deliver to");
        for (var line : most(sheet.wrap(sheet.bold, 14, a.name(), right - left), 2)) {
            y -= 17;
            sheet.text(sheet.bold, 14, left, y, line);
        }
        var place = new ArrayList<String>();
        for (var part : List.of(a.house(), a.area(), a.city() + ", " + a.state())) {
            if (!part.isEmpty()) {
                place.addAll(sheet.wrap(sheet.regular, 10.5f, part, right - left));
            }
        }
        for (var line : most(place, 5)) {
            y -= 13;
            sheet.text(sheet.regular, 10.5f, left, y, line);
        }
        y -= 30;
        grey(9, y + 2, "PIN");
        sheet.text(sheet.bold, 28, left + 24, y, a.pin());
        y -= 16;
        sheet.text(sheet.regular, 10.5f, left, y, "Phone " + InvoicePaper.phone(order.phone()));
        y -= 10;
        sheet.line(left, y, right, y, 1.2f, 0);

        // the cash the courier collects: none, when the order was paid online
        y -= 52;
        sheet.frame(left, y, right - left, 44, 1.6f);
        sheet.text(sheet.bold, 9, left + 8, y + 28, order.paid() ? "NOTHING TO COLLECT" : "CASH TO COLLECT");
        int things = order.lines().stream().mapToInt(l -> l.quantity()).sum();
        grey(8.5f, y + 12, things == 1 ? "1 thing" : things + " things", left + 8);
        sheet.right(sheet.bold, 24, right - 8, y + 13, order.paid() ? "PAID" : Rupees.of(order.total()));

        // the order and its invoice
        y -= 20;
        sheet.text(sheet.bold, 12, left, y, "Order " + order.shown());
        var packed = order.at(Status.PACKED);
        sheet.right(sheet.regular, 8.5f, right, y, "Packed " + InvoicePaper.day(packed == null ? invoice.issuedAt() : packed));
        y -= 13;
        sheet.text(sheet.regular, 9, left, y, "Invoice " + invoice.number());
        y -= 9;
        sheet.line(left, y, right, y, 0.8f, 0);

        // where it goes back
        y -= 11;
        grey(7.5f, y, "If it cannot be delivered, please return it to");
        for (var line : most(sheet.wrap(sheet.bold, 8.5f, invoice.seller().name(), right - left), 2)) {
            y -= 11;
            sheet.text(sheet.bold, 8.5f, left, y, line);
        }
        int room = Math.max(0, (int) ((y - MARGIN) / 10));
        for (var line : most(sheet.wrap(sheet.regular, 8, returnAddress, right - left), Math.min(room, 5))) {
            y -= 10;
            sheet.text(sheet.regular, 8, left, y, line);
        }
    }

    /** At most this many lines; the last one ends in "…" when some are left out. */
    private static List<String> most(List<String> lines, int most) {
        if (lines.size() <= most) {
            return lines;
        }
        var kept = new ArrayList<>(lines.subList(0, most));
        if (most > 0) {
            var last = kept.get(most - 1);
            kept.set(most - 1, (last.length() > 2 ? last.substring(0, last.length() - 2) : last) + "…");
        }
        return kept;
    }

    private void grey(float points, float y, String text) throws IOException {
        grey(points, y, text, left);
    }

    private void grey(float points, float y, String text, float x) throws IOException {
        sheet.ink(GREY);
        sheet.text(sheet.regular, points, x, y, text);
        sheet.ink(0);
    }
}

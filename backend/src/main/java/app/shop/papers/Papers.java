package app.shop.papers;

import java.io.IOException;
import java.io.UncheckedIOException;

import app.shop.orders.CreditNotes.Note;
import app.shop.orders.Invoices.Bill;
import app.shop.orders.Invoices.Invoice;
import app.shop.orders.Orders.Order;
import app.shop.settings.Settings;

import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

/** Writes the papers of an order as PDF: its invoice, the label of its parcel, and the credit note of its return. */
@Service
public class Papers {

    private final Settings settings;
    private final byte[] regular;
    private final byte[] bold;

    Papers(Settings settings) {
        this.settings = settings;
        this.regular = font("fonts/DejaVuSans.ttf");
        this.bold = font("fonts/DejaVuSans-Bold.ttf");
    }

    /** The invoice, on A4 pages. */
    public byte[] invoice(Bill bill) {
        return a4(InvoicePaper.of(bill));
    }

    /** The credit note of a return, on A4 pages, laid out as the invoice it lowers. */
    public byte[] creditNote(Note note) {
        return a4(InvoicePaper.of(note));
    }

    private byte[] a4(InvoicePaper.Doc doc) {
        var shop = settings.shopName();
        try (var sheet = new Sheet(PDRectangle.A4, regular, bold, doc.title() + " " + doc.number(), shop)) {
            new InvoicePaper(sheet, doc, shop).write();
            return sheet.done();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The label of the parcel of a packed order, 4 by 6 inches. A parcel that cannot be delivered goes back to the
     * return address, or else to the address of the seller on the invoice.
     */
    public byte[] label(Order order, Invoice invoice) {
        var shop = settings.shopName();
        var back = settings.seller().returnAddress();
        try (var sheet = new Sheet(new PDRectangle(LabelPaper.WIDTH, LabelPaper.HEIGHT), regular, bold,
                "Label of order " + order.shown(), shop)) {
            new LabelPaper(sheet, order, invoice, shop, back.isEmpty() ? invoice.seller().address() : back).write();
            return sheet.done();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * A PDF to save or print, not to open inside the page: the pages of the shop allow nothing to be shown inside them.
     * "name" is the name of the file, such as invoice-AZ-26-27-000001.pdf.
     */
    public static ResponseEntity<byte[]> download(String name, byte[] pdf) {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .body(pdf);
    }

    private static byte[] font(String path) {
        try (var in = new ClassPathResource(path).getInputStream()) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("The font " + path + " is missing", e);
        }
    }
}

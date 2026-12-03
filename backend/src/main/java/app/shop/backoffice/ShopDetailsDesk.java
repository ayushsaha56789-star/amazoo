package app.shop.backoffice;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import app.shop.backoffice.Forms.ShopDetails;
import app.shop.backoffice.Forms.ShopDetailsText;
import app.shop.catalogue.Catalogue;
import app.shop.delivery.States;
import app.shop.orders.Invoices;
import app.shop.platform.Refused;
import app.shop.settings.Settings;
import app.shop.staff.ActivityLog;
import app.shop.staff.ActivityLog.Change;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The details of the shop that its invoices print: who sells, from where, with which GSTIN, where returns go, and the
 * start of every invoice number. Only the owner sees and changes them, and every change is written to the log.
 */
@Service
class ShopDetailsDesk {

    /**
     * A GSTIN: the code of the state, the PAN of the business, the number of its registration in that state, Z, and a
     * letter that checks all the others.
     */
    private static final Pattern GSTIN = Pattern.compile("[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]");

    private static final String CHARACTERS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final String AGAIN = " Please copy it again from the GST certificate.";

    private final Settings settings;
    private final Catalogue catalogue;
    private final ActivityLog log;

    ShopDetailsDesk(Settings settings, Catalogue catalogue, ActivityLog log) {
        this.settings = settings;
        this.catalogue = catalogue;
        this.log = log;
    }

    ShopDetails details() {
        var seller = settings.seller();
        return new ShopDetails(settings.shopName(), seller.legalName(), seller.address(), seller.gstin(),
                seller.returnAddress(), settings.invoicePrefix(), catalogue.onSaleWithoutGstRate());
    }

    /**
     * A tax invoice names the seller as the GST certificate does, so with a GSTIN the legal name and the address are
     * needed too. The invoices made before keep the details they had.
     */
    @Transactional
    ShopDetails change(ShopDetailsText text) {
        var legalName = text.legalName().strip().replaceAll("\\s+", " ");
        var address = lines(text.address());
        var gstin = text.gstin().replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        var returnAddress = lines(text.returnAddress());
        var prefix = text.invoicePrefix().strip().toUpperCase(Locale.ROOT);
        if (!gstin.isEmpty()) {
            var wrong = wrongGstin(gstin);
            if (wrong != null) {
                throw new Refused("gstin", wrong);
            }
            if (legalName.isEmpty()) {
                throw new Refused("legalName", "A tax invoice names the seller as the GST certificate does. Please write"
                        + " the legal name.");
            }
            if (address.isEmpty()) {
                throw new Refused("address", "A tax invoice gives the address of the seller as the GST certificate does."
                        + " Please write it.");
            }
        }
        if (!Invoices.PREFIX.matcher(prefix).matches()) {
            throw new Refused("invoicePrefix", "Please write 1 to 4 capital letters or digits, such as AZ.");
        }
        var before = details();
        var changes = new ArrayList<Change>();
        differ(changes, "Legal name", before.legalName(), legalName);
        differ(changes, "Address", before.address(), address);
        differ(changes, "GSTIN", before.gstin(), gstin);
        differ(changes, "Return address", before.returnAddress(), returnAddress);
        differ(changes, "Invoice numbers start with", before.invoicePrefix(), prefix);
        if (!changes.isEmpty()) {
            settings.change(Map.of("seller.legal-name", legalName, "seller.address", address, "seller.gstin", gstin,
                    "seller.return-address", returnAddress, "invoice.prefix", prefix));
            log.write("shop", 0, "Changed the details of the shop.", changes);
        }
        return details();
    }

    /** What is wrong with a GSTIN, in words for people, or null when nothing is. */
    static @Nullable String wrongGstin(String gstin) {
        if (gstin.length() != 15) {
            return "A GSTIN has 15 letters and digits, and this one has " + gstin.length() + "." + AGAIN;
        }
        if (!GSTIN.matcher(gstin).matches()) {
            return "This does not look like a GSTIN, such as 29ABCDE1234F1Z5." + AGAIN;
        }
        if (States.ofGstCode(gstin.substring(0, 2)).isEmpty()) {
            return "A GSTIN starts with the code of its state, and " + gstin.substring(0, 2) + " is not one." + AGAIN;
        }
        if (checkCharacter(gstin.substring(0, 14)) != gstin.charAt(14)) {
            return "A letter or digit of this GSTIN is wrong: its last one does not fit the others." + AGAIN;
        }
        return null;
    }

    /** The last character of a GSTIN, worked out from the 14 before it as the GST network does. */
    static char checkCharacter(String first) {
        int sum = 0;
        for (int i = 0; i < 14; i++) {
            int product = CHARACTERS.indexOf(first.charAt(i)) * (i % 2 == 0 ? 1 : 2);
            sum += product / 36 + product % 36;
        }
        return CHARACTERS.charAt((36 - sum % 36) % 36);
    }

    /** An address as lines without spaces around them, and without empty ones. */
    private static String lines(String text) {
        return String.join("\n", text.lines().map(line -> line.strip().replaceAll("\\s+", " "))
                .filter(line -> !line.isEmpty()).toList());
    }

    /** An address with several lines is one line in the log. */
    private static void differ(List<Change> out, String what, String before, String after) {
        if (!before.equals(after)) {
            out.add(new Change(what, Phrases.brief(before), Phrases.brief(after)));
        }
    }
}

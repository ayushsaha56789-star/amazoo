package app.shop.backoffice;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import app.shop.backoffice.Forms.CareDetails;
import app.shop.backoffice.Forms.Commission;
import app.shop.backoffice.Forms.CommissionText;
import app.shop.backoffice.Forms.ShopDetails;
import app.shop.backoffice.Forms.ShopDetailsText;
import app.shop.catalogue.Catalogue;
import app.shop.catalogue.CatalogueEditor;
import app.shop.delivery.States;
import app.shop.orders.CreditNotes;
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
 * start of every invoice number; and how shoppers reach a person, as the help page shows it. Only the owner sees and
 * changes them, and every change is written to the log.
 */
@Service
class ShopDetailsDesk {

    /**
     * A GSTIN: the code of the state, the PAN of the business, the number of its registration in that state, Z, and a
     * letter that checks all the others.
     */
    private static final Pattern GSTIN = Pattern.compile("[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]");

    /**
     * A phone number of India, without its spaces and dashes: a mobile, a landline with its area code, or a toll-free
     * number.
     */
    private static final Pattern PHONE = Pattern.compile("\\+91[1-9][0-9]{9}|0[1-9][0-9]{9}|[6-9][0-9]{9}|18[06]0[0-9]{6,7}");

    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s.]+(\\.[^@\\s.]+)+");

    static final String NOT_A_PHONE = "Please write a phone number of India, such as 98765 43210, 080 4123 4567 or 1800 123"
            + " 4567.";

    static final String PERCENT = "Please write a percent above 0 and below 100, with at most 2 digits after the point.";

    private static final String CHARACTERS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final String AGAIN = " Please copy it again from the GST certificate.";

    private final Settings settings;
    private final Catalogue catalogue;
    private final CatalogueEditor editor;
    private final ActivityLog log;

    ShopDetailsDesk(Settings settings, Catalogue catalogue, CatalogueEditor editor, ActivityLog log) {
        this.settings = settings;
        this.catalogue = catalogue;
        this.editor = editor;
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
            throw new Refused("invoicePrefix", "Please write 1 to 3 capital letters or digits, such as AZ.");
        }
        if (prefix.equals(CreditNotes.PREFIX)) {
            throw new Refused("invoicePrefix", "Credit notes start with " + CreditNotes.PREFIX + ", so invoices may not."
                    + " Please write other letters, such as AZ.");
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

    CareDetails care() {
        var care = settings.care();
        return new CareDetails(care.phone(), care.email(), care.hours(), care.officerName(), care.officerDesignation(),
                care.officerPhone(), care.officerEmail());
    }

    /**
     * The rules ask to show the grievance officer with their designation and how to reach them, so a name needs those,
     * and those need a name. The rest may stay empty.
     */
    @Transactional
    CareDetails changeCare(CareDetails text) {
        var phone = phone("phone", text.phone());
        var email = email("email", text.email());
        var hours = text.hours().strip().replaceAll("\\s+", " ");
        var officerName = text.officerName().strip().replaceAll("\\s+", " ");
        var officerDesignation = text.officerDesignation().strip().replaceAll("\\s+", " ");
        var officerPhone = phone("officerPhone", text.officerPhone());
        var officerEmail = email("officerEmail", text.officerEmail());
        if (officerName.isEmpty() && !(officerDesignation + officerPhone + officerEmail).isEmpty()) {
            throw new Refused("officerName", "Please write the name of the grievance officer.");
        }
        if (!officerName.isEmpty() && officerDesignation.isEmpty()) {
            throw new Refused("officerDesignation", "The rules ask to show what the grievance officer is in the shop."
                    + " Please write it, such as: Customer care manager.");
        }
        if (!officerName.isEmpty() && officerPhone.isEmpty() && officerEmail.isEmpty()) {
            throw new Refused("officerEmail", "Please write how shoppers reach the grievance officer: an email address,"
                    + " a phone number, or both.");
        }
        var before = care();
        var changes = new ArrayList<Change>();
        differ(changes, "Customer care phone", before.phone(), phone);
        differ(changes, "Customer care email", before.email(), email);
        differ(changes, "Customer care hours", before.hours(), hours);
        differ(changes, "Grievance officer", before.officerName(), officerName);
        differ(changes, "Grievance officer's designation", before.officerDesignation(), officerDesignation);
        differ(changes, "Grievance officer's phone", before.officerPhone(), officerPhone);
        differ(changes, "Grievance officer's email", before.officerEmail(), officerEmail);
        if (!changes.isEmpty()) {
            settings.change(Map.of("care.phone", phone, "care.email", email, "care.hours", hours, "grievance.name",
                    officerName, "grievance.designation", officerDesignation, "grievance.phone", officerPhone,
                    "grievance.email", officerEmail));
            log.write("shop", 0, "Changed how shoppers reach a person.", changes);
        }
        return care();
    }

    Commission commission() {
        return new Commission(settings.commission().orElse(null));
    }

    /**
     * What Amazoo keeps of the price of a thing another seller sells. Empty takes it away, and with it every product of
     * another seller off sale, until it is set again.
     */
    @Transactional
    Commission changeCommission(CommissionText text) {
        var given = text.percent();
        var percent = given == null ? "" : given.stripTrailingZeros().toPlainString();
        var was = settings.commission().map(rate -> rate.stripTrailingZeros().toPlainString()).orElse("");
        if (!percent.equals(was)) {
            settings.change(Map.of("marketplace.commission", percent));
            if (was.isEmpty() || percent.isEmpty()) {
                // the products of other sellers go on sale or off it: the search reads them again
                editor.sellingChanged(null);
            }
            log.write("shop", 0, percent.isEmpty() ? "Took the commission away: nothing of other sellers is on sale."
                    : "Set the commission of other sellers.", List.of(new Change("Commission", shown(was), shown(percent))));
        }
        return commission();
    }

    private static String shown(String percent) {
        return percent.isEmpty() ? "" : percent + "%";
    }

    /** A phone number as it was written, with single spaces; empty stays empty. */
    private static String phone(String field, String text) {
        var phone = text.strip().replaceAll("\\s+", " ");
        if (!phone.isEmpty() && !PHONE.matcher(phone.replaceAll("[\\s().-]", "")).matches()) {
            throw new Refused(field, NOT_A_PHONE);
        }
        return phone;
    }

    /** An email address in small letters; empty stays empty. */
    private static String email(String field, String text) {
        var email = text.strip().toLowerCase(Locale.ROOT);
        if (!email.isEmpty() && !EMAIL.matcher(email).matches()) {
            throw new Refused(field, "This does not look like an email address, such as help@example.com.");
        }
        return email;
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

package app.shop.sellers;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import app.shop.catalogue.CatalogueEditor;
import app.shop.messages.Outbox;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.settings.Settings;
import app.shop.staff.ActivityLog;
import app.shop.staff.SellerAccounts;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who applies to sell on the shop, and what an owner decides. Somebody signed in on the shop applies with their mobile
 * number and the email address they confirmed there; the application waits until an owner approves it, which makes
 * the seller's account on the admin website and emails the link to it, or refuses it, with a reason the applicant
 * reads. An approved seller can be stopped, with a reason, and the account is switched off at once. A mobile number,
 * a PAN and a GSTIN have one application at a time that is waiting or approved, and a mobile number makes at most
 * {@value #APPLICATIONS} applications in 30 days. Every step is in the log of the shop.
 */
@Service
public class Sellers {

    /** At most this many applications of one mobile number in {@link #WITHIN}, so that nobody floods the owners. */
    static final int APPLICATIONS = 3;
    static final Duration WITHIN = Duration.ofDays(30);
    static final int SHOWN_NAME = 60;
    static final int BUSINESS = 100;
    static final int CONTACT = 80;
    static final int ADDRESS = 200;
    static final int TOWN = 60;
    static final int HOLDER = 100;
    static final int REASON = 500;
    /** At most this many applications on a page of the owners. */
    static final int PAGE = 200;

    private static final String PURPOSE = "seller";
    private static final String GONE = "There is no such application.";
    private static final Pattern UNSEEN = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Z}\\s]+");
    private static final Pattern WEB = Pattern.compile(
            "(?i)(://|www\\.|@|\\.(com|in|net|org|co|io|me|info|biz|xyz|app|shop|store|link|ly)\\b)");
    private static final Pattern PHONE = Pattern.compile("\\p{Nd}(?:[ .-]?\\p{Nd}){8,}");
    /** An application, with when its seller was stopped, if it was. */
    private static final String SELECT = """
            select * from (
              select a.id, a.shown_name, a.business_name, a.contact_name, a.mobile, a.email, a.pan, a.gstin, a.address,
                     a.town, a.state, a.pin, a.holder, a.bank_last4, a.ifsc, a.status, a.reason, a.account_id,
                     a.seller_id, a.created_at, a.decided_at, s.stopped_at
              from seller_application a left join seller s on s.id = a.seller_id
            ) as application
            """;

    private final JdbcClient jdbc;
    private final BankNumbers banks;
    private final SellerAccounts accounts;
    private final ActivityLog log;
    private final Outbox outbox;
    private final Settings settings;
    private final CatalogueEditor catalogue;
    private final Clock clock;

    public enum SellerStatus {
        WAITING, APPROVED, REFUSED, STOPPED;

        String code() {
            return name().toLowerCase(Locale.ROOT);
        }

        static SellerStatus of(String code) {
            return valueOf(code.toUpperCase(Locale.ROOT));
        }
    }

    /** What somebody typed on the page "Sell on Amazoo", besides the mobile number and email address of the account. */
    public record Form(@Nullable String shownName, @Nullable String businessName, @Nullable String contactName,
            @Nullable String pan, @Nullable String gstin, @Nullable String address, @Nullable String town,
            @Nullable String state, @Nullable String pin, @Nullable String holder, @Nullable String account,
            @Nullable String accountAgain, @Nullable String ifsc) {}

    /**
     * An application as it is kept, with only the last 4 digits of the bank account. Once approved, "account" is the
     * seller's account on the admin website and "sellerId" the row of seller its products belong to.
     */
    public record Seller(long id, String shownName, String businessName, String contactName, String mobile,
            String email, String pan, String gstin, String address, String town, String state, String pin,
            String holder, String bankLast4, String ifsc, SellerStatus status, @Nullable String reason,
            @Nullable Long account, @Nullable Long sellerId, Instant createdAt, @Nullable Instant decidedAt,
            @Nullable Instant stoppedAt) {}

    /** The seller's account has a link to choose a password: shown this one time, and emailed when "emailed". */
    public record Invited(Seller seller, String token, boolean emailed) {}

    /**
     * How shoppers reach a seller, as the e-commerce rules ask the shop to show: customer care, the website and the
     * Udyam number when the seller has them ("" when not), and the grievance officer who answers complaints, with a
     * phone, an email address or both.
     */
    public record Contact(String carePhone, String careEmail, String website, String udyam, String officerName,
            String officerDesignation, String officerPhone, String officerEmail) {}

    /** How shoppers reach a seller, as the seller typed it. */
    public record ContactForm(@Nullable String carePhone, @Nullable String careEmail, @Nullable String website,
            @Nullable String udyam, @Nullable String officerName, @Nullable String officerDesignation,
            @Nullable String officerPhone, @Nullable String officerEmail) {}

    /**
     * A seller as shoppers see them: "seller" is the row their products belong to, the address is where their parcels
     * come from, "since" when the shop approved them, and "selling" whether they sell now.
     */
    public record Shown(long seller, String shownName, String businessName, String address, String town, String state,
            String pin, String gstin, Contact contact, @Nullable Instant since, boolean selling) {}

    Sellers(JdbcClient jdbc, BankNumbers banks, SellerAccounts accounts, ActivityLog log, Outbox outbox,
            Settings settings, CatalogueEditor catalogue, Clock clock) {
        this.jdbc = jdbc;
        this.banks = banks;
        this.accounts = accounts;
        this.log = log;
        this.outbox = outbox;
        this.settings = settings;
        this.catalogue = catalogue;
        this.clock = clock;
    }

    /** A new application, of the mobile number (+91 and 10 digits) and the confirmed email address of an account. */
    @Transactional
    public Seller apply(String mobile, String email, Form form) {
        var shown = line(form.shownName(), "shownName", SHOWN_NAME, "Please write the name the shop shows for you.");
        if (WEB.matcher(shown).find()) {
            throw new Refused("shownName", "Please leave web and email addresses out of the name: shoppers see it.");
        }
        if (PHONE.matcher(shown).find()) {
            throw new Refused("shownName", "Please leave phone numbers out of the name: shoppers see it.");
        }
        var business = line(form.businessName(), "businessName", BUSINESS,
                "Please write the name of the business, as the GST certificate has it.");
        var contact = line(form.contactName(), "contactName", CONTACT, "Please write the name of who we talk to.");
        var pan = Checks.pan(form.pan());
        var state = Checks.state(form.state());
        var gstin = Checks.gstin(form.gstin(), pan, state);
        var address = line(form.address(), "address", ADDRESS, "Please write the address the courier picks up from.");
        var town = line(form.town(), "town", TOWN, "Please write the town or city.");
        var pin = Checks.pin(form.pin());
        var holder = line(form.holder(), "holder", HOLDER, "Please write the name on the bank account.");
        var account = Checks.account(form.account(), form.accountAgain());
        var ifsc = Checks.ifsc(form.ifsc());

        // one application at a time for each number, so two at once wait for each other
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:key, 0))").param("key", "seller " + mobile)
                .query((rs, n) -> n).single();
        for (var open : jdbc.sql(SELECT + " where status in ('waiting', 'approved') and (mobile = :mobile or pan = :pan"
                + " or gstin = :gstin)").param("mobile", mobile).param("pan", pan).param("gstin", gstin)
                .query(Sellers::seller).list()) {
            if (open.mobile().equals(mobile)) {
                throw new Refused("application", open.status() == SellerStatus.WAITING
                        ? "Your application is waiting for an answer already. We email you when there is one."
                        : "This mobile number has a seller account already.");
            }
            if (open.pan().equals(pan)) {
                throw new Refused("pan", "A business with this PAN has applied already, or sells here already.");
            }
            throw new Refused("gstin", "A business with this GSTIN has applied already, or sells here already.");
        }
        int lately = jdbc.sql("select count(*) from seller_application where mobile = :mobile and created_at > :since")
                .param("mobile", mobile).param("since", at(clock.instant().minus(WITHIN))).query(Integer.class).single();
        if (lately >= APPLICATIONS) {
            throw new Refused("application", "This mobile number applied " + APPLICATIONS + " times in the last 30 days."
                    + " Please wait a few days before you apply again.");
        }
        long id;
        try {
            id = jdbc.sql("""
                    insert into seller_application (shown_name, business_name, contact_name, mobile, email, pan, gstin, address,
                                         town, state, pin, holder, bank_account, bank_last4, ifsc, created_at)
                    values (:shown, :business, :contact, :mobile, :email, :pan, :gstin, :address, :town, :state, :pin,
                            :holder, :bank, :last4, :ifsc, :now)
                    returning id
                    """)
                    .param("shown", shown).param("business", business).param("contact", contact).param("mobile", mobile)
                    .param("email", email).param("pan", pan).param("gstin", gstin).param("address", address)
                    .param("town", town).param("state", state).param("pin", pin).param("holder", holder)
                    .param("bank", banks.lock(account)).param("last4", account.substring(account.length() - 4))
                    .param("ifsc", ifsc).param("now", now()).query(Long.class).single();
        } catch (DuplicateKeyException e) {
            throw new Refused("application", "A business with this PAN or GSTIN applied at the same moment. Please"
                    + " load the page again.");
        }
        log.write("seller", id, contact + " applied to sell as " + shown + " (" + business + ", GSTIN " + gstin + ").");
        return find(id).orElseThrow();
    }

    /** The applications of a mobile number, newest first. */
    public List<Seller> mine(String mobile) {
        return jdbc.sql(SELECT + " where mobile = :mobile order by created_at desc, id desc").param("mobile", mobile)
                .query(Sellers::seller).list();
    }

    /** The applications with this status, or all, newest first. */
    public List<Seller> list(@Nullable SellerStatus status) {
        return jdbc.sql(SELECT + " where (cast(:status as text) is null or status = :status)"
                + " order by created_at desc, id desc limit :page")
                .param("status", status == null ? null : status.code(), Types.VARCHAR).param("page", PAGE)
                .query(Sellers::seller).list();
    }

    /** How many applications wait for an answer. */
    public int waiting() {
        return jdbc.sql("select count(*) from seller_application where status = 'waiting'").query(Integer.class).single();
    }

    public Optional<Seller> find(long id) {
        return jdbc.sql(SELECT + " where id = :id").param("id", id).query(Sellers::seller).optional();
    }

    /** The other applications of the same mobile number, PAN or GSTIN, newest first. */
    public List<Seller> others(Seller seller) {
        return jdbc.sql(SELECT + " where id <> :id and (mobile = :mobile or pan = :pan or gstin = :gstin)"
                + " order by created_at desc, id desc limit :page")
                .param("id", seller.id()).param("mobile", seller.mobile()).param("pan", seller.pan())
                .param("gstin", seller.gstin()).param("page", PAGE).query(Sellers::seller).list();
    }

    /** The seller of an account on the admin website: approved, or stopped since. */
    public Optional<Seller> ofAccount(long account) {
        return jdbc.sql(SELECT + " where account_id = :account order by status = 'approved' desc, decided_at desc limit 1")
                .param("account", account).query(Sellers::seller).optional();
    }

    /**
     * Approves a waiting application: makes the row of seller that the new seller's products belong to, under the name
     * shoppers see, and the seller's account on the admin website, with the work of a seller only, and a link to choose
     * a password. "site" is the address of the admin website, such as https://admin.example.com:
     * with it, the link goes to the seller by email too.
     */
    @Transactional
    public Invited approve(long id, @Nullable String site) {
        var seller = locked(id);
        if (seller.status() != SellerStatus.WAITING) {
            throw new Refused("status", already(seller));
        }
        var invitation = accounts.invite(seller.contactName(), seller.email());
        long made = jdbc.sql("insert into seller (name, created_at) values (:name, :now) returning id")
                .param("name", seller.shownName()).param("now", now()).query(Long.class).single();
        jdbc.sql("""
                update seller_application set status = 'approved', account_id = :account, seller_id = :seller,
                                              decided_at = :now
                where id = :id
                """)
                .param("account", invitation.account()).param("seller", made).param("now", now()).param("id", id)
                .update();
        log.write("seller", id, "Approved the application of " + seller.shownName() + " (" + seller.businessName()
                + "). The seller's account is for " + seller.contactName() + ", " + seller.email() + ".");
        return invited(id, invitation.token(), site, "approved");
    }

    /** A new link for an approved seller, whose invitation ran out, or who forgot the password or lost the phone. */
    @Transactional
    public Invited link(long id, @Nullable String site) {
        var seller = locked(id);
        if (seller.status() != SellerStatus.APPROVED || seller.account() == null) {
            throw new Refused("status", "Only an approved seller gets a new link.");
        }
        var invitation = accounts.link(seller.account());
        log.write("seller", id, "Made a new link for " + seller.shownName() + " to sign in.");
        return invited(id, invitation.token(), site, "link");
    }

    /** Refuses a waiting application. The applicant reads the reason. */
    @Transactional
    public Seller refuse(long id, @Nullable String reason) {
        var why = line(reason, "reason", REASON, "Please write why. The applicant reads it.");
        var seller = locked(id);
        if (seller.status() != SellerStatus.WAITING) {
            throw new Refused("status", already(seller));
        }
        jdbc.sql("update seller_application set status = 'refused', reason = :reason, decided_at = :now where id = :id")
                .param("reason", why).param("now", now()).param("id", id).update();
        log.write("seller", id, "Refused the application of " + seller.shownName() + " (" + seller.businessName()
                + "): " + why);
        mail(seller, "Your application to sell on " + settings.shopName(), "Hello " + seller.contactName() + ",\n\n"
                + "we cannot take your application to sell on " + settings.shopName() + " as " + seller.shownName()
                + ". The reason:\n\n" + why + "\n\nYou may apply again on the page \"Sell on " + settings.shopName()
                + "\".");
        return find(id).orElseThrow();
    }

    /**
     * Stops an approved seller: the seller's account is switched off at once, and the row of seller says since when.
     * The seller reads the reason.
     */
    @Transactional
    public Seller stop(long id, @Nullable String reason) {
        var why = line(reason, "reason", REASON, "Please write why. The seller reads it.");
        var seller = locked(id);
        if (seller.status() != SellerStatus.APPROVED || seller.account() == null || seller.sellerId() == null) {
            throw new Refused("status", "Only an approved seller can be stopped.");
        }
        accounts.off(seller.account());
        jdbc.sql("update seller_application set status = 'stopped', reason = :reason where id = :id")
                .param("reason", why).param("id", id).update();
        jdbc.sql("update seller set stopped_at = :now where id = :seller").param("now", now())
                .param("seller", seller.sellerId()).update();
        // its products are off sale at once, also in carts and wishlists (Catalogue.SELLS); the search reads them again
        catalogue.sellingChanged(seller.sellerId());
        log.write("seller", id, "Stopped the seller " + seller.shownName() + " (" + seller.businessName()
                + "). The seller's account is switched off: " + why);
        mail(seller, "Your seller account on " + settings.shopName() + " is stopped", "Hello " + seller.contactName()
                + ",\n\nyour seller account on " + settings.shopName() + " as " + seller.shownName()
                + " is stopped, and you cannot sign in with it any more. The reason:\n\n" + why);
        return find(id).orElseThrow();
    }

    /**
     * How shoppers reach the seller of an account, as they last wrote it; empty until they first do. An account that
     * belongs to no seller, or to one who is stopped, has none to write.
     */
    public Optional<Contact> contact(long account) {
        return ofAccount(account).filter(s -> s.sellerId() != null).flatMap(s -> contactOf(s.sellerId()));
    }

    /**
     * The seller of an account writes how shoppers reach them. The customer care phone and email, and the grievance
     * officer with their designation and a phone, an email address or both, are needed; the website and the Udyam
     * number are written only when the seller has them. The first time, the seller's products that were put on sale go
     * on sale, once the owner has set the commission. Every change goes into the log.
     */
    @Transactional
    public Contact writeContact(long account, ContactForm form) {
        var seller = ofAccount(account).filter(s -> s.status() == SellerStatus.APPROVED && s.sellerId() != null)
                .orElseThrow(() -> new NotFound("This account belongs to no seller who sells."));
        var contact = new Contact(
                Checks.phone("carePhone", form.carePhone(), "Please write the phone number shoppers call."),
                Checks.email("careEmail", form.careEmail(), "Please write the email address shoppers write to."),
                Checks.website(form.website()), Checks.udyam(form.udyam()),
                Checks.words("officerName", form.officerName(), CONTACT,
                        "Please write the full name of the person who answers complaints."),
                Checks.words("officerDesignation", form.officerDesignation(), CONTACT,
                        "Please write what they are in the business, such as: Owner, or Customer care manager."),
                Checks.phone("officerPhone", form.officerPhone(), null),
                Checks.email("officerEmail", form.officerEmail(), null));
        if (contact.officerPhone().isEmpty() && contact.officerEmail().isEmpty()) {
            throw new Refused("officerEmail", "Please write how shoppers reach the grievance officer: an email address,"
                    + " a phone number, or both.");
        }
        long sellerId = seller.sellerId();
        var before = contactOf(sellerId);
        if (before.filter(contact::equals).isPresent()) {
            return contact;
        }
        jdbc.sql("""
                insert into seller_contact (seller_id, care_phone, care_email, website, udyam, officer_name,
                  officer_designation, officer_phone, officer_email, changed_at)
                values (:seller, :carePhone, :careEmail, :website, :udyam, :officerName, :officerDesignation,
                  :officerPhone, :officerEmail, :now)
                on conflict (seller_id) do update set care_phone = excluded.care_phone,
                  care_email = excluded.care_email, website = excluded.website, udyam = excluded.udyam,
                  officer_name = excluded.officer_name, officer_designation = excluded.officer_designation,
                  officer_phone = excluded.officer_phone, officer_email = excluded.officer_email,
                  changed_at = excluded.changed_at
                """).param("seller", sellerId).param("carePhone", contact.carePhone())
                .param("careEmail", contact.careEmail()).param("website", contact.website())
                .param("udyam", contact.udyam()).param("officerName", contact.officerName())
                .param("officerDesignation", contact.officerDesignation())
                .param("officerPhone", contact.officerPhone()).param("officerEmail", contact.officerEmail())
                .param("now", now()).update();
        if (before.isEmpty()) {
            // its products that were put on sale may go on sale now (Catalogue.SELLS); the search reads them again
            catalogue.sellingChanged(sellerId);
        }
        log.write("seller", seller.id(), seller.shownName() + (before.isEmpty() ? " wrote" : " changed")
                + " how shoppers reach them: " + changed(before.orElse(null), contact) + ".");
        return contact;
    }

    /**
     * What a shopper reads of a seller who was approved: the names, the address the parcels come from, the GSTIN, how
     * to reach them, when they started, and whether they sell now. Empty for the shop's own row, for a seller who never
     * wrote how shoppers reach them, and for anything else.
     */
    public Optional<Shown> shown(long sellerId) {
        return jdbc.sql(SELECT + " where seller_id = :seller and status in ('approved', 'stopped')")
                .param("seller", sellerId).query(Sellers::seller).optional()
                .flatMap(s -> contactOf(sellerId).map(c -> new Shown(sellerId, s.shownName(), s.businessName(),
                        s.address(), s.town(), s.state(), s.pin(), s.gstin(), c, s.decidedAt(), sells(sellerId))));
    }

    /** Where the parcels of each row of seller come from, "town, state", for the products of other sellers only. */
    public Map<Long, String> places() {
        var places = new HashMap<Long, String>();
        jdbc.sql("select seller_id, town, state from seller_application where seller_id is not null").query(rs -> {
            places.put(rs.getLong("seller_id"), rs.getString("town") + ", " + rs.getString("state"));
        });
        return places;
    }

    private Optional<Contact> contactOf(long sellerId) {
        return jdbc.sql("select * from seller_contact where seller_id = :seller").param("seller", sellerId)
                .query((rs, n) -> new Contact(rs.getString("care_phone"), rs.getString("care_email"),
                        rs.getString("website"), rs.getString("udyam"), rs.getString("officer_name"),
                        rs.getString("officer_designation"), rs.getString("officer_phone"),
                        rs.getString("officer_email")))
                .optional();
    }

    /** What changed, in words for the log: the names of the details, never the numbers and addresses themselves. */
    private static String changed(@Nullable Contact before, Contact after) {
        var names = new ArrayList<String>();
        if (before == null || !before.carePhone().equals(after.carePhone())) {
            names.add("customer care phone");
        }
        if (before == null || !before.careEmail().equals(after.careEmail())) {
            names.add("customer care email");
        }
        if (before == null || !before.website().equals(after.website())) {
            names.add("website");
        }
        if (before == null || !before.udyam().equals(after.udyam())) {
            names.add("Udyam number");
        }
        if (before == null || !before.officerName().equals(after.officerName())
                || !before.officerDesignation().equals(after.officerDesignation())) {
            names.add("grievance officer");
        }
        if (before == null || !before.officerPhone().equals(after.officerPhone())
                || !before.officerEmail().equals(after.officerEmail())) {
            names.add("grievance officer's phone and email");
        }
        return String.join(", ", names);
    }

    /**
     * When the shopper of a mobile number deletes their account: the applications that are waiting or were refused go.
     * Those of a seller who was approved stay, as the record of whom the shop worked with.
     */
    public int forget(String mobile) {
        return jdbc.sql("delete from seller_application where mobile = :mobile and status in ('waiting', 'refused')")
                .param("mobile", mobile).update();
    }

    /** The whole account number, for paying the seller. Never shown on a page. */
    String bankAccount(long id) {
        return banks.open(jdbc.sql("select bank_account from seller_application where id = :id").param("id", id)
                .query(byte[].class).single());
    }

    private Invited invited(long id, String token, @Nullable String site, String why) {
        var seller = find(id).orElseThrow();
        if (site == null) {
            return new Invited(seller, token, false);
        }
        var shop = settings.shopName();
        var first = why.equals("approved")
                ? "your application to sell on " + shop + " as " + seller.shownName() + " is approved."
                : "here is a new link for your seller account on " + shop + ".";
        mail(seller, "Your seller account on " + shop, "Hello " + seller.contactName() + ",\n\n" + first + "\n\n"
                + "Open this link to choose a password, and to set up an app on your phone for the codes that come with"
                + " it:\n\n" + site + "/invitation#" + token + "\n\nThe link works once, for "
                + SellerAccounts.LINK_DAYS + " days. Then sign in on " + site + " with this email address.");
        return new Invited(seller, token, true);
    }

    private void mail(Seller seller, String subject, String body) {
        outbox.mail(seller.mobile(), seller.email(), PURPOSE, subject, body);
    }

    /**
     * Whether the products of a row of seller may be sold. The shop's own row, the first one, sells. Another seller
     * sells once approved, until stopped, only while the owner has set the commission, and once they have written how
     * shoppers reach them: approving does not wait for it, so the owner can answer the applications, but the seller
     * sells nothing before both are there. The same rule as Catalogue.SELLS.
     */
    public boolean sells(long sellerId) {
        return jdbc.sql("""
                select id = (select min(id) from seller) as own, stopped_at is null as going,
                       exists (select 1 from seller_contact c where c.seller_id = seller.id) as reachable
                from seller where id = :id
                """).param("id", sellerId)
                .query((rs, n) -> rs.getBoolean("going") && (rs.getBoolean("own")
                        || settings.commission().isPresent() && rs.getBoolean("reachable")))
                .optional().orElse(false);
    }

    /** Whether a row of seller was stopped. */
    public boolean stopped(long sellerId) {
        return jdbc.sql("select stopped_at is not null from seller where id = :id").param("id", sellerId)
                .query(Boolean.class).optional().orElse(false);
    }

    /** Whether the seller of a row has written how shoppers reach them. The shop's own row needs not. */
    public boolean reachable(long sellerId) {
        return jdbc.sql("select exists (select 1 from seller_contact where seller_id = :id)").param("id", sellerId)
                .query(Boolean.class).single();
    }

    private Seller locked(long id) {
        jdbc.sql("select id from seller_application where id = :id for update").param("id", id).query(Long.class)
                .optional().orElseThrow(() -> new NotFound(GONE));
        return find(id).orElseThrow();
    }

    private static String already(Seller seller) {
        return switch (seller.status()) {
            case WAITING -> "This application is still waiting.";
            case APPROVED -> "This application was approved already.";
            case REFUSED -> "This application was refused already.";
            case STOPPED -> "This seller was stopped already.";
        };
    }

    /** One line as typed, tidied: invisible characters and runs of spaces go. */
    private static String line(@Nullable String typed, String field, int most, String missing) {
        var text = typed == null ? "" : UNSEEN.matcher(typed).replaceAll(" ").strip();
        if (text.isEmpty()) {
            throw new Refused(field, missing);
        }
        if (text.length() > most) {
            throw new Refused(field, "Please keep this under " + most + " letters.");
        }
        return text;
    }

    private OffsetDateTime now() {
        return at(clock.instant());
    }

    private static OffsetDateTime at(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        var at = rs.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }

    private static Seller seller(ResultSet rs, int row) throws SQLException {
        return new Seller(rs.getLong("id"), rs.getString("shown_name"), rs.getString("business_name"),
                rs.getString("contact_name"), rs.getString("mobile"), rs.getString("email"), rs.getString("pan"),
                rs.getString("gstin"), rs.getString("address"), rs.getString("town"), rs.getString("state"),
                rs.getString("pin"), rs.getString("holder"), rs.getString("bank_last4"), rs.getString("ifsc"),
                SellerStatus.of(rs.getString("status")), rs.getString("reason"), rs.getObject("account_id", Long.class),
                rs.getObject("seller_id", Long.class), rs.getObject("created_at", OffsetDateTime.class).toInstant(), instant(rs, "decided_at"),
                instant(rs, "stopped_at"));
    }
}

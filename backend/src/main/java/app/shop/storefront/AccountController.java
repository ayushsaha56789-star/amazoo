package app.shop.storefront;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import app.shop.alerts.Alerts;
import app.shop.alerts.PriceAlerts;
import app.shop.complaints.Complaints;
import app.shop.customer.Codes;
import app.shop.customer.Customers;
import app.shop.customer.Sessions;
import app.shop.customer.Sessions.Session;
import app.shop.delivery.Delivery;
import app.shop.messages.Outbox;
import app.shop.platform.Refused;
import app.shop.reviews.Reviews;
import app.shop.sellers.SellerRatings;
import app.shop.sellers.Sellers;
import app.shop.settings.Settings;
import app.shop.storefront.Checkout.OrderPage;
import app.shop.storefront.ComplaintController.ComplaintPage;
import app.shop.storefront.SignInController.CodeSent;
import app.shop.storefront.Views.CartPage;
import app.shop.storefront.Views.ListSharing;
import app.shop.storefront.Views.WishlistPage;
import app.shop.wishlist.Shares;

import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.json.JsonMapper;

/**
 * What the shop keeps about a shopper who signed in, for them to download, and deleting their account (phase 5B-2), as
 * the privacy page promises. Deleting asks for a code first, the one that signs in, so that only the person with the
 * phone can do it, and not somebody who only got hold of a browser that is signed in.
 */
@RestController
@RequestMapping("/api/shop/account")
class AccountController {

    /**
     * Everything the shop keeps about a shopper, as a file for them: their account with what they agreed to, the
     * browsers signed in to it, their orders, complaints, alerts, price alerts, reviews, wishlist with its link when
     * it is shared, cart, applications to sell on the shop, ratings of sellers, and the texts and emails of the last
     * week, with the codes in them hidden. "alsoKept" says what else the shop keeps, which is not in the file.
     */
    record YourData(String shop, Instant madeAt, Customers.About account, List<Sessions.Device> signedIn,
            List<OrderPage> orders, List<ComplaintPage> complaints, List<Alerts.Kept> alerts,
            List<PriceAlerts.KeptPriceAlert> priceAlerts, List<Reviews.KeptReview> reviews, WishlistPage wishlist,
            ListSharing wishlistSharing, CartPage cart, List<SellerSignUpController.SellerApplication> sellerApplications,
            List<SellerRatings.KeptRating> sellerRatings, List<Message> messages, List<String> alsoKept) {}

    /** A text or an email to the shopper. "channel" is "text" or "email"; "email" is the address an email went to. */
    record Message(String channel, @Nullable String email, String purpose, String body, Instant at,
            Outbox.SendState state) {}

    /**
     * What deleting the account does now. "notYet" says what is still under way, when something is: the account can be
     * deleted once it is over. "stays" is what the shop keeps all the same, and why.
     */
    record Deleting(@Nullable String notYet, List<String> stays) {}

    record DeleteTry(@Nullable String code) {}

    /** The account is deleted, and the browser signed out. "kept" is how many of its orders the law keeps. */
    record Gone(int kept) {}

    static final String ORDERS_STAY = "Your orders, with their invoices, returns and refunds, are kept for about 8"
            + " years, as the tax laws ask. Once your account is deleted, the shop shows them to nobody any more, not"
            + " even to somebody who gets your mobile number later: only our staff can still look them up, for the"
            + " law.";
    static final String RECORD_STAYS = "Our record of what our staff did with your orders, such as packing them, is"
            + " kept for a year, so that mistakes and misuse can be found. Then it goes.";
    static final String CODES_STAY = "The codes we texted you are kept for a day, scrambled so that nobody can read"
            + " them, so that nobody can ask for too many. Then they go.";
    static final String SELLER_STAYS = "If you sell on the shop, or did, your application with the details of your"
            + " business stays, as the shop's record of whom it worked with. Applications that wait for an answer or"
            + " were refused go.";
    static final String BACKUPS_STAY = "Our backups keep everything for up to 13 months, locked so that only the shop"
            + " can open them. They are never used to bring one account back: if the whole shop is ever brought back"
            + " from an older backup, the accounts deleted since then are deleted again.";

    /** What the shop keeps when an account is deleted. */
    static final List<String> STAYS = List.of(ORDERS_STAY, RECORD_STAYS, CODES_STAY, SELLER_STAYS, BACKUPS_STAY);

    /** What the shop keeps besides the file: the orders are in it. */
    static final List<String> ALSO_KEPT = List.of(RECORD_STAYS, CODES_STAY, BACKUPS_STAY);

    private final Shoppers shoppers;
    private final Guests guests;
    private final Codes codes;
    private final Leaving leaving;
    private final Customers customers;
    private final Sessions sessions;
    private final Checkout checkout;
    private final Complaints complaints;
    private final Alerts alerts;
    private final PriceAlerts priceAlerts;
    private final Reviews reviews;
    private final SellerRatings ratings;
    private final Shares shares;
    private final Sellers sellers;
    private final Storefront storefront;
    private final Outbox outbox;
    private final Settings settings;
    private final JsonMapper json;
    private final Clock clock;

    AccountController(Shoppers shoppers, Guests guests, Codes codes, Leaving leaving, Customers customers,
            Sessions sessions, Checkout checkout, Complaints complaints, Alerts alerts, PriceAlerts priceAlerts,
            Reviews reviews, SellerRatings ratings, Shares shares, Sellers sellers, Storefront storefront,
            Outbox outbox, Settings settings, JsonMapper json, Clock clock) {
        this.shoppers = shoppers;
        this.guests = guests;
        this.codes = codes;
        this.leaving = leaving;
        this.customers = customers;
        this.sessions = sessions;
        this.checkout = checkout;
        this.complaints = complaints;
        this.alerts = alerts;
        this.priceAlerts = priceAlerts;
        this.reviews = reviews;
        this.ratings = ratings;
        this.shares = shares;
        this.sellers = sellers;
        this.storefront = storefront;
        this.outbox = outbox;
        this.settings = settings;
        this.json = json;
        this.clock = clock;
    }

    /** The file to save, such as amazoo-your-data-2026-12-05.json, laid out to be read by a person too. */
    @GetMapping("/data")
    ResponseEntity<byte[]> data(HttpServletRequest request) {
        var data = yourData(signedIn(request));
        var name = fileName(data.shop(), LocalDate.ofInstant(data.madeAt(), Delivery.INDIA));
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .body(json.writerWithDefaultPrettyPrinter().writeValueAsBytes(data));
    }

    @GetMapping("/delete")
    Deleting deleting(HttpServletRequest request) {
        var session = signedIn(request);
        try {
            leaving.check(session);
            return new Deleting(null, STAYS);
        } catch (Refused underWay) {
            return new Deleting(underWay.getMessage(), STAYS);
        }
    }

    /** Texts the code that deletes the account, as long as nothing of it is under way. */
    @PostMapping(path = "/delete/code", consumes = MediaType.APPLICATION_JSON_VALUE)
    CodeSent deleteCode(HttpServletRequest request) {
        var session = signedIn(request);
        leaving.check(session);
        var sent = codes.send(session.phone(), request.getRemoteAddr());
        long seconds = (sent.again().toMillis() + 999) / 1000;
        return new CodeSent(sent.phone().shown(), (int) Math.min(seconds, Integer.MAX_VALUE));
    }

    /** The code was right: the account goes, and this browser is a new guest, with nothing. */
    @PostMapping("/delete")
    Gone delete(@RequestBody DeleteTry attempt, HttpServletRequest request, HttpServletResponse response) {
        var session = signedIn(request);
        // what is under way is said before the code is checked, so that it costs no try
        leaving.check(session);
        codes.use(session.phone(), attempt.code());
        int kept = leaving.leave(session);
        shoppers.forget(response);
        guests.forget(response);
        return new Gone(kept);
    }

    /** The views the shopper sees in the shop, so that the file shows nothing staff or the shop keep to themselves. */
    YourData yourData(Session session) {
        var customer = session.customer();
        var messages = outbox.lastWeekTo(session.phone().number()).stream()
                .map(m -> new Message(m.email() == null ? "text" : "email", m.email(), m.purpose(), m.body(), m.at(),
                        m.state()))
                .toList();
        return new YourData(settings.shopName(), clock.instant(), customers.about(customer), sessions.of(customer),
                checkout.every(session), complaints.everyOf(customer).stream().map(ComplaintController::page).toList(),
                alerts.everyOf(customer), priceAlerts.everyOf(customer), reviews.everyOf(customer),
                storefront.wishlist(session.owner()), WishlistShareController.sharing(shares.of(session.owner())),
                storefront.cart(session.owner(), null),
                SellerSignUpController.applications(sellers.mine(session.phone().number())),
                ratings.everyOf(customer), messages, ALSO_KEPT);
    }

    static String fileName(String shop, LocalDate day) {
        var slug = shop.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return (slug.isEmpty() ? "shop" : slug) + "-your-data-" + day + ".json";
    }

    private Session signedIn(HttpServletRequest request) {
        return shoppers.session(request)
                .orElseThrow(() -> new Refused("phone", "Please sign in first: your account is kept with your mobile"
                        + " number."));
    }
}

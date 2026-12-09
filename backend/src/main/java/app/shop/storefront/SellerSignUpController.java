package app.shop.storefront;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import app.shop.customer.Customers;
import app.shop.customer.Networks;
import app.shop.customer.Sessions.Session;
import app.shop.delivery.States;
import app.shop.platform.Refused;
import app.shop.sellers.Sellers;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The page "Sell on Amazoo": somebody signed in applies to sell on the shop, with the mobile number they signed in with
 * and the email address they confirmed on their account page, and sees what became of their applications.
 */
@RestController
@RequestMapping("/api/shop/sellers")
class SellerSignUpController {

    /** At most this many tries in an hour from one network, from the networks around it, and from all. */
    private static final int FROM_ONE_PLACE = 20;
    private static final int FROM_AROUND = 60;
    private static final int IN_ALL = 600;

    /**
     * What the page shows: whether the browser is signed in, its mobile number as people read it and the confirmed
     * email address, if any; the states with their GST codes; and the applications of the number, newest first.
     */
    record SellerSignUp(boolean signedIn, @Nullable String mobile, @Nullable String email, List<GstState> states,
            List<SellerApplication> applications) {}

    /** A state, and the first 2 digits of the GSTINs registered in it. */
    record GstState(String name, String code) {}

    /**
     * An application as its maker sees it: "reason" says why it was refused or stopped, and "decidedAt" when it was
     * approved or refused, or when the seller was stopped. "bankLast4" are the last 4 digits of the account number:
     * the whole number is never shown again.
     */
    record SellerApplication(Sellers.SellerStatus status, @Nullable String reason, String shownName, String businessName,
            String contactName, String email, String pan, String gstin, String address, String town, String state,
            String pin, String holder, String bankLast4, String ifsc, Instant appliedAt, @Nullable Instant decidedAt) {}

    /** What is typed on the page. The account number is typed twice. */
    record SellerAsk(@Nullable String shownName, @Nullable String businessName, @Nullable String contactName,
            @Nullable String pan, @Nullable String gstin, @Nullable String address, @Nullable String town,
            @Nullable String state, @Nullable String pin, @Nullable String holder, @Nullable String account,
            @Nullable String accountAgain, @Nullable String ifsc) {}

    private static final List<GstState> STATES = States.ALL.stream()
            .flatMap(s -> States.gstCode(s).map(code -> new GstState(s, code)).stream()).toList();

    private final Sellers sellers;
    private final Shoppers shoppers;
    private final Customers customers;
    private final PerNetwork tries;

    SellerSignUpController(Sellers sellers, Shoppers shoppers, Customers customers, Networks networks, Clock clock) {
        this.sellers = sellers;
        this.shoppers = shoppers;
        this.customers = customers;
        this.tries = new PerNetwork(networks, clock, FROM_ONE_PLACE, FROM_AROUND, IN_ALL);
    }

    @GetMapping
    SellerSignUp page(HttpServletRequest request) {
        return shoppers.session(request).map(this::page)
                .orElseGet(() -> new SellerSignUp(false, null, null, STATES, List.of()));
    }

    @PostMapping
    SellerSignUp apply(@RequestBody SellerAsk ask, HttpServletRequest request) {
        var session = shoppers.session(request).orElseThrow(() -> new Refused("phone", "Please sign in first: we know"
                + " sellers by their mobile number."));
        var email = customers.email(session.customer()).orElseThrow(() -> new Refused("email", "Please add your email"
                + " address on your account page first: the link to your seller account comes by email."));
        if (tries.tooMany(request.getRemoteAddr())) {
            throw new Refused("application", "Too many applications came from your internet connection this hour."
                    + " Please try again later.");
        }
        sellers.apply(session.phone().number(), email, new Sellers.Form(ask.shownName(), ask.businessName(),
                ask.contactName(), ask.pan(), ask.gstin(), ask.address(), ask.town(), ask.state(), ask.pin(),
                ask.holder(), ask.account(), ask.accountAgain(), ask.ifsc()));
        return page(session);
    }

    private SellerSignUp page(Session session) {
        return new SellerSignUp(true, session.phone().shown(), customers.email(session.customer()).orElse(null), STATES,
                applications(sellers.mine(session.phone().number())));
    }

    static List<SellerApplication> applications(List<Sellers.Seller> mine) {
        return mine.stream().map(s -> new SellerApplication(s.status(), s.reason(), s.shownName(), s.businessName(),
                s.contactName(), s.email(), s.pan(), s.gstin(), s.address(), s.town(), s.state(), s.pin(), s.holder(),
                s.bankLast4(), s.ifsc(), s.createdAt(),
                s.status() == Sellers.SellerStatus.STOPPED ? s.stoppedAt() : s.decidedAt())).toList();
    }
}

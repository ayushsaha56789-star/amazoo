package app.shop.storefront;

import java.time.Instant;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import app.shop.customer.Codes;
import app.shop.customer.Customers;
import app.shop.customer.Phone;
import app.shop.messages.Outbox;
import app.shop.platform.NotFound;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Signing in with a code sent to the phone, and signing out. Until the shop really sends texts (phase 5), the laptop
 * has a test inbox that shows them. The email address of an account is in {@link EmailController}.
 */
@RestController
@RequestMapping("/api/shop")
class SignInController {

    /**
     * Who is shopping: the phone number of the account, or nothing for a guest, and the email address the account
     * confirmed, if any. "notice" is what to say beside the box for the number, "emailNotice" beside the box for an
     * email address; "testInbox" is true where the texts and emails are shown instead of sent.
     */
    record Shopper(@Nullable String phone, @Nullable String email, String notice, String emailNotice,
            boolean testInbox) {}

    record CodeAsk(@Nullable String phone) {}

    /** A code is on its way to "phone"; another can be asked for after "again" seconds. */
    record CodeSent(String phone, int again) {}

    record CodeTry(@Nullable String phone, @Nullable String code) {}

    /** Signed in. "kept" is how many things this browser had in its cart and wishlist; they are in the account now. */
    record Welcome(String phone, int kept) {}

    /** "everywhere": every browser of the account is signed out, not only this one. */
    record SignOut(@Nullable Boolean everywhere) {}

    record InboxText(String body, Instant at) {}

    /** The texts of the last day to one number, newest first. */
    record TestInbox(List<InboxText> texts) {}

    private final Codes codes;
    private final Customers customers;
    private final Shoppers shoppers;
    private final Guests guests;
    private final Outbox outbox;
    private final boolean testInbox;

    SignInController(Codes codes, Customers customers, Shoppers shoppers, Guests guests, Outbox outbox,
            @Value("${shop.texts.test-inbox:false}") boolean testInbox) {
        this.codes = codes;
        this.customers = customers;
        this.shoppers = shoppers;
        this.guests = guests;
        this.outbox = outbox;
        this.testInbox = testInbox;
    }

    @GetMapping("/me")
    Shopper me(HttpServletRequest request) {
        var session = shoppers.session(request);
        return shopper(session.map(s -> s.phone().shown()).orElse(null),
                session.flatMap(s -> customers.email(s.customer())).orElse(null));
    }

    @PostMapping("/sign-in/code")
    CodeSent code(@RequestBody CodeAsk ask, HttpServletRequest request) {
        var sent = codes.send(Phone.of(ask.phone()), request.getRemoteAddr());
        long seconds = (sent.again().toMillis() + 999) / 1000;
        return new CodeSent(sent.phone().shown(), (int) Math.min(seconds, Integer.MAX_VALUE));
    }

    @PostMapping("/sign-in")
    Welcome signIn(@RequestBody CodeTry attempt, HttpServletRequest request, HttpServletResponse response) {
        var phone = Phone.of(attempt.phone());
        codes.use(phone, attempt.code());
        var signedIn = shoppers.signIn(phone, request);
        shoppers.remember(response, signedIn.token());
        guests.forget(response);
        return new Welcome(phone.shown(), signedIn.kept());
    }

    /** The browser is a new guest after this, with an empty cart and wishlist; signing in again brings them back. */
    @PostMapping("/sign-out")
    Shopper signOut(@RequestBody SignOut out, HttpServletRequest request, HttpServletResponse response) {
        shoppers.signOut(request, Boolean.TRUE.equals(out.everywhere()));
        shoppers.forget(response);
        guests.forget(response);
        return shopper(null, null);
    }

    @GetMapping("/test-inbox")
    TestInbox testInbox(@RequestParam(required = false) @Nullable String phone) {
        if (!testInbox) {
            throw new NotFound("There is no test inbox here.");
        }
        return new TestInbox(outbox.textsTo(Phone.of(phone).number()).stream()
                .map(t -> new InboxText(t.body(), t.at())).toList());
    }

    private Shopper shopper(@Nullable String phone, @Nullable String email) {
        return new Shopper(phone, email, Customers.NOTICE, Customers.EMAIL_NOTICE, testInbox);
    }
}

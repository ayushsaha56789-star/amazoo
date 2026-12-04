package app.shop.storefront;

import java.time.Instant;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import app.shop.customer.Codes;
import app.shop.customer.Customers;
import app.shop.customer.Sessions.Session;
import app.shop.messages.Outbox;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * An email address for the account of a shopper who signed in. It is kept only once the code sent to it was typed, and
 * from then on what the shop texts them goes there too; removing it stops that. The codes that sign in, or confirm an
 * order, never go by email. Until the shop really sends emails (phase 5), the laptop has a test mailbox that shows
 * them.
 */
@RestController
@RequestMapping("/api/shop")
class EmailController {

    record EmailAsk(@Nullable String email) {}

    /** A code is on its way to "email"; another can be asked for after "again" seconds. */
    record EmailCodeSent(String email, int again) {}

    record EmailTry(@Nullable String email, @Nullable String code) {}

    /** The email address of the account now; none once it was removed. */
    record AccountEmail(@Nullable String email) {}

    record InboxMail(String subject, String body, Instant at) {}

    /** The emails of the last day to one address, newest first. */
    record TestMailbox(List<InboxMail> mails) {}

    private final Codes codes;
    private final Customers customers;
    private final Shoppers shoppers;
    private final Outbox outbox;
    private final boolean testInbox;

    EmailController(Codes codes, Customers customers, Shoppers shoppers, Outbox outbox,
            @Value("${shop.texts.test-inbox:false}") boolean testInbox) {
        this.codes = codes;
        this.customers = customers;
        this.shoppers = shoppers;
        this.outbox = outbox;
        this.testInbox = testInbox;
    }

    @PostMapping("/email/code")
    EmailCodeSent code(@RequestBody EmailAsk ask, HttpServletRequest request) {
        var session = signedIn(request);
        var email = Customers.email(ask.email());
        var sent = codes.sendForEmail(session.phone(), email, request.getRemoteAddr());
        long seconds = (sent.again().toMillis() + 999) / 1000;
        return new EmailCodeSent(email, (int) Math.min(seconds, Integer.MAX_VALUE));
    }

    /** The code was right: the address is the account's from now on, in place of one it had. */
    @PostMapping("/email")
    AccountEmail keep(@RequestBody EmailTry attempt, HttpServletRequest request) {
        var session = signedIn(request);
        var email = Customers.email(attempt.email());
        codes.useForEmail(session.phone(), email, attempt.code());
        customers.keepEmail(session.customer(), email);
        return new AccountEmail(email);
    }

    /** Nothing more is emailed to the address. Removing one that is not the account's any more changes nothing. */
    @PostMapping("/email/remove")
    AccountEmail remove(@RequestBody EmailAsk ask, HttpServletRequest request) {
        var session = signedIn(request);
        customers.dropEmail(session.customer(), Customers.email(ask.email()));
        return new AccountEmail(customers.email(session.customer()).orElse(null));
    }

    @GetMapping("/test-mailbox")
    TestMailbox testMailbox(@RequestParam(required = false) @Nullable String email) {
        if (!testInbox) {
            throw new NotFound("There is no test mailbox here.");
        }
        return new TestMailbox(outbox.mailsTo(Customers.email(email)).stream()
                .map(m -> new InboxMail(m.subject(), m.body(), m.at())).toList());
    }

    private Session signedIn(HttpServletRequest request) {
        return shoppers.session(request)
                .orElseThrow(() -> new Refused("phone", "Please sign in first: the email address is kept with your"
                        + " mobile number."));
    }
}

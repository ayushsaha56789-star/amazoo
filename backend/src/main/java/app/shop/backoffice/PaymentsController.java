package app.shop.backoffice;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import app.shop.payments.DailyMatch;
import app.shop.staff.Person;

import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The money paid online, for who looks after the money: the daily match with the payment gateway, day by day, with
 * the differences to look into, and the refunds that need a person. A difference is closed with the reason, and a
 * refund that failed can be sent again.
 */
@RestController
@RequestMapping("/api/admin/payments")
class PaymentsController {

    /**
     * A day matched with the gateway: what it took ("paid", in "payments" payments), gave back ("refunded", in
     * "refunds" refunds), and paid into the bank ("settled"), less its "fees". "open" is how many of the day's
     * differences are still open. "shown" is the day as people read it.
     */
    record MatchedDay(LocalDate day, String shown, Instant matchedAt, int payments, String paid, int refunds,
            String refunded, String fees, String settled, int open) {}

    /**
     * A difference of the match, for a person to look into: of a payment, or of a refund ("refund"), with the
     * gateway's number of it ("what"). "said" is what is wrong, in a sentence. "number" is its order's, when it is
     * known; "shop" and "theirs" are its amounts at the shop and at the gateway, when they have it.
     */
    record MatchDifference(long id, LocalDate day, String shown, String what, boolean refund, DailyMatch.Mismatch kind,
            String said, @Nullable String number, @Nullable String shop, @Nullable String theirs) {}

    /**
     * A refund that needs a person: one that failed ("failed"), which can be sent again, or one that waits while the
     * gateway says no, with the gateway's reason ("trouble"). "reference" is the shop's own number of it.
     */
    record StuckRefund(long id, String number, String amount, String reference, boolean failed,
            @Nullable String trouble, Instant madeAt) {}

    /**
     * The page: whether shoppers can pay online ("on"), and through which gateway; the days of the last 30 that were
     * matched, the latest first; the open differences, the oldest first ("more" when there are more than these); and
     * the refunds that need a person.
     */
    record PaymentsView(boolean on, String gateway, List<MatchedDay> days, List<MatchDifference> differences,
            boolean more, List<StuckRefund> refunds) {}

    /** Why a difference of the match is closed: kept in the log and seen by the accountant. */
    record CloseDifference(
            @NotNull @NotBlank(message = "Please write why.") @Size(max = 300, message = "Please keep this under 300 letters.") String reason) {}

    /** The page after something was done, and a sentence on what was done. */
    record PaymentsDone(PaymentsView page, String said) {}

    private final PaymentsDesk desk;

    PaymentsController(PaymentsDesk desk) {
        this.desk = desk;
    }

    @GetMapping
    PaymentsView view() {
        return desk.view();
    }

    /**
     * Matches a day that is over with the gateway, such as 2026-12-04, also again: what it finds replaces what was
     * found before, and a difference a person closed stays closed.
     */
    @PostMapping("/days/{day}")
    PaymentsDone match(@PathVariable String day) {
        return desk.match(day);
    }

    @PostMapping("/differences/{id}/close")
    PaymentsDone close(@PathVariable long id, @Valid @RequestBody CloseDifference text,
            @AuthenticationPrincipal Person person) {
        return desk.close(id, text.reason(), person.id());
    }

    /** Sends a refund that failed again, as a new refund that counts in its place. */
    @PostMapping("/refunds/{id}/again")
    PaymentsDone again(@PathVariable long id, @AuthenticationPrincipal Person person) {
        return desk.again(id, person.id());
    }
}

package app.shop.backoffice;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import app.shop.orders.Cash;
import app.shop.staff.Person;

import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The cash that couriers collect at the door, for who looks after the money: write down what a courier paid into the
 * bank with its list of parcels, see for every delivered parcel the cash expected, received and still open, and close a
 * difference that will not be paid, with the reason.
 */
@RestController
@RequestMapping("/api/admin/cash")
class CashController {

    /**
     * All the cash of the delivered parcels in its parts: what was expected is what was received, what people settled,
     * what waits for the courier and what is missing, less what the courier paid too much ("tooMuch", only when there
     * is some). "settled" has a minus sign when people settled more cash paid too much than cash not paid. The counts
     * are the parcels of each list, and "payments" those written down.
     */
    record CashSums(String expected, String received, String settled, String waiting, String missing,
            @Nullable String tooMuch, int waitingCount, int missingCount, int doneCount, int payments) {}

    /**
     * One delivered parcel and its cash. "open" is what is still to come, or with "tooMuch" what came more than
     * expected. "settled" is what people closed, with a minus sign when that was cash paid too much.
     */
    record CashRow(String number, Instant deliveredAt, String name, String city, @Nullable String courier,
            @Nullable String tracking, String expected, String received, String settled, String open, boolean tooMuch,
            Cash.Standing state) {}

    record CashList(CashSums sums, List<CashRow> rows, int total, int page, int pages) {}

    /** One parcel of a payment: what the payment paid for it, and where its cash stands now. */
    record PaidRow(String number, @Nullable String tracking, String amount, Cash.Standing state, String open,
            boolean tooMuch) {}

    /** A payment from a courier into the bank: "paidOn" as 2026-12-03, and "day" as people read it. */
    record PaymentRow(long id, String courier, String reference, LocalDate paidOn, String day, String amount,
            @Nullable String madeBy, Instant madeAt, List<PaidRow> parcels) {}

    record PaymentList(CashSums sums, List<PaymentRow> rows, int total, int page, int pages) {}

    /**
     * A payment as it was typed: who paid, the bank's reference, the day it came (2026-12-03), how much came, and the
     * courier's list, one parcel a line: its tracking or order number, then its cash.
     */
    record PaymentText(
            @NotNull @NotBlank(message = "Please write who paid, such as Shiprocket.") @Size(max = 60, message = "Please keep this under 60 letters.") String courier,
            @NotNull @NotBlank(message = "Please write the bank's reference (UTR).") @Size(max = 60, message = "This reference is too long.") String reference,
            @NotNull @NotBlank(message = "Please choose the day the money came into the bank.") String paidOn,
            @NotNull @NotBlank(message = "Please write how much came into the bank.") @Size(max = 30, message = "This amount is too long.") String amount,
            @NotNull @NotBlank(message = "Please write the parcels of the courier's list, one a line.") @Size(max = 100_000, message = "This list is too long. Please write it down in parts.") String parcels) {}

    /** What was written down, and a sentence on how the cash of its parcels stands now. */
    record Recorded(PaymentRow payment, String said) {}

    /** Why the rest of the cash of a parcel is closed: kept in the log and seen by the accountant. */
    record CloseText(
            @NotNull @NotBlank(message = "Please write why.") @Size(max = 300, message = "Please keep this under 300 letters.") String reason) {}

    /** The parcel after its difference was closed, and a sentence on what was closed. */
    record Settled(CashRow parcel, String said) {}

    private final CashDesk desk;

    CashController(CashDesk desk) {
        this.desk = desk;
    }

    /**
     * The parcels of one list: "missing" (the first), "waiting" or "done". "q" looks in order numbers, phones, the
     * courier's numbers and names.
     */
    @GetMapping
    CashList list(@RequestParam(defaultValue = "missing") String state, @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "1") int page) {
        return desk.list(state, q, page);
    }

    /** The payments from couriers, the latest first. */
    @GetMapping("/payments")
    PaymentList payments(@RequestParam(defaultValue = "1") int page) {
        return desk.payments(page);
    }

    @PostMapping("/payments")
    Recorded record(@Valid @RequestBody PaymentText text, @AuthenticationPrincipal Person person) {
        return desk.record(text, person.id());
    }

    /** Closes what is still open on the cash of the parcel of the order with this number. */
    @PostMapping("/parcels/{number}/close")
    Settled close(@PathVariable String number, @Valid @RequestBody CloseText text,
            @AuthenticationPrincipal Person person) {
        return desk.close(number, text.reason(), person.id());
    }
}

package app.shop.backoffice;

import java.math.BigDecimal;
import java.util.List;

import app.shop.sellers.Payouts;
import app.shop.sellers.Payouts.PayoutBank;
import app.shop.sellers.Payouts.PayoutDue;
import app.shop.sellers.Payouts.PayoutRates;
import app.shop.sellers.Payouts.PayoutRow;
import app.shop.sellers.Payouts.PayoutStatement;
import app.shop.staff.Person;

import io.swagger.v3.oas.annotations.Operation;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What the shop pays other sellers, for who looks after the money: the rates, what is due today, making the payouts,
 * each with its statement, the bank account to pay into while it is due, and marking it paid with the bank's number
 * for the payment. Only the owner changes the rates, as the accountant confirms them.
 */
@RestController
@RequestMapping("/api/admin/payouts")
class PayoutsController {

    /** The rates, what a payout would be today seller by seller, and the payouts made, newest first. */
    record PayoutOverview(PayoutRates rates, List<PayoutDue> due, List<PayoutRow> payouts) {}

    /** The TCS and TDS rates and the GST on the commission, in percent; empty leaves one unset. */
    record PayoutRatesForm(@Nullable BigDecimal tcs, @Nullable BigDecimal tds, @Nullable BigDecimal commissionGst) {}

    /** A department's own commission in percent; empty takes the commission of the Shop details page. */
    record DepartmentCommissionForm(@Nullable BigDecimal percent) {}

    /** The bank's number for the payment (UTR). */
    record PayoutPaidForm(@Nullable String reference) {}

    private final Payouts payouts;

    PayoutsController(Payouts payouts) {
        this.payouts = payouts;
    }

    @Operation(operationId = "payouts")
    @GetMapping
    PayoutOverview page() {
        return new PayoutOverview(payouts.rates(), payouts.due(), payouts.list(null));
    }

    /** Makes a payout for every seller with something due, at today's rates. */
    @Operation(operationId = "makePayouts")
    @PostMapping("/make")
    List<PayoutRow> make(@AuthenticationPrincipal Person person) {
        return payouts.make(person.id());
    }

    @Operation(operationId = "payoutStatement")
    @GetMapping("/{id}")
    PayoutStatement statement(@PathVariable long id) {
        return payouts.statement(id, null);
    }

    /** The whole account number, to pay a payout that is due: written in the log. */
    @Operation(operationId = "payoutBank")
    @PostMapping("/{id}/bank")
    PayoutBank bank(@PathVariable long id) {
        return payouts.bank(id);
    }

    @Operation(operationId = "payoutPaid")
    @PostMapping("/{id}/paid")
    PayoutRow paid(@PathVariable long id, @RequestBody PayoutPaidForm form,
            @AuthenticationPrincipal Person person) {
        return payouts.paid(id, form.reference(), person.id());
    }

    @Operation(operationId = "changePayoutRates")
    @PutMapping("/rates")
    PayoutRates rates(@RequestBody PayoutRatesForm form) {
        return payouts.changeRates(form.tcs(), form.tds(), form.commissionGst());
    }

    @Operation(operationId = "changeDepartmentCommission")
    @PutMapping("/rates/departments/{id}")
    PayoutRates department(@PathVariable long id, @RequestBody DepartmentCommissionForm form) {
        return payouts.changeDepartment(id, form.percent());
    }
}

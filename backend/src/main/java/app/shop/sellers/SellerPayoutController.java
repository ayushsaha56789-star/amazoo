package app.shop.sellers;

import java.util.List;

import app.shop.platform.NotFound;
import app.shop.sellers.Payouts.PayoutRow;
import app.shop.sellers.Payouts.PayoutStatement;
import app.shop.staff.Person;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A seller's own payouts on the admin website, newest first, each with its statement: what they sold, what the shop
 * kept, the taxes, and what went into their bank account. A stopped seller still sees them; another seller's payout
 * is "not found".
 */
@RestController
@RequestMapping("/api/seller/payouts")
class SellerPayoutController {

    private final Payouts payouts;

    SellerPayoutController(Payouts payouts) {
        this.payouts = payouts;
    }

    @Operation(operationId = "sellerPayouts")
    @GetMapping
    List<PayoutRow> list(@AuthenticationPrincipal Person person) {
        return payouts.list(seller(person));
    }

    @Operation(operationId = "sellerPayout")
    @GetMapping("/{id}")
    PayoutStatement statement(@AuthenticationPrincipal Person person, @PathVariable long id) {
        return payouts.statement(id, seller(person));
    }

    private long seller(Person person) {
        return payouts.sellerOfAccount(person.id())
                .orElseThrow(() -> new NotFound("This account belongs to no seller."));
    }
}

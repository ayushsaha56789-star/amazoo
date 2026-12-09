package app.shop.backoffice;

import app.shop.backoffice.Forms.CareDetails;
import app.shop.backoffice.Forms.Commission;
import app.shop.backoffice.Forms.CommissionText;
import app.shop.backoffice.Forms.ShopDetails;
import app.shop.backoffice.Forms.ShopDetailsText;
import app.shop.backoffice.Forms.TextRegistrationText;
import app.shop.backoffice.TextsDesk.TextRegistration;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The details of the shop that its invoices print, and how shoppers reach a person. Only the owner comes here. */
@RestController
@RequestMapping("/api/admin/shop-details")
class ShopDetailsController {

    private final ShopDetailsDesk desk;
    private final TextsDesk texts;

    ShopDetailsController(ShopDetailsDesk desk, TextsDesk texts) {
        this.desk = desk;
        this.texts = texts;
    }

    @GetMapping
    ShopDetails details() {
        return desk.details();
    }

    @PutMapping
    ShopDetails change(@Valid @RequestBody ShopDetailsText text) {
        return desk.change(text);
    }

    /** Customer care and the grievance officer, as the help page of the shop shows them. */
    @GetMapping("/help")
    CareDetails care() {
        return desk.care();
    }

    @PutMapping("/help")
    CareDetails changeCare(@Valid @RequestBody CareDetails text) {
        return desk.changeCare(text);
    }

    /** What Amazoo keeps of the price of a thing another seller sells, in percent; none until the owner sets it. */
    @GetMapping("/commission")
    Commission commission() {
        return desk.commission();
    }

    @PutMapping("/commission")
    Commission changeCommission(@Valid @RequestBody CommissionText text) {
        return desk.changeCommission(text);
    }

    /**
     * The texts as the owner registered them on the DLT platform, and how sending goes. The keys of the SMS and email
     * services are not here: they are only ever set on the server.
     */
    @GetMapping("/texts")
    @Operation(operationId = "textRegistration")
    TextRegistration texts() {
        return texts.page();
    }

    @PutMapping("/texts")
    @Operation(operationId = "changeTextRegistration")
    TextRegistration changeTexts(@Valid @RequestBody TextRegistrationText text) {
        return texts.change(text);
    }
}

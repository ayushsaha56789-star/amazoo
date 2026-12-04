package app.shop.backoffice;

import app.shop.backoffice.Forms.CareDetails;
import app.shop.backoffice.Forms.ShopDetails;
import app.shop.backoffice.Forms.ShopDetailsText;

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

    ShopDetailsController(ShopDetailsDesk desk) {
        this.desk = desk;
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
}

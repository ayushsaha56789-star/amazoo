package app.shop.storefront;

import jakarta.servlet.http.HttpServletRequest;

import app.shop.storefront.Views.Picks;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Other things to look at: next to a product, the same for everybody, and next to the cart of the browser that asks.
 * "pin" is the PIN code the shopper has chosen, if any.
 */
@RestController
@RequestMapping("/api/shop")
class PicksController {

    private final Picking picking;
    private final Shoppers shoppers;

    PicksController(Picking picking, Shoppers shoppers) {
        this.picking = picking;
        this.shoppers = shoppers;
    }

    @GetMapping("/products/{slug}/picks")
    Picks productPicks(@PathVariable String slug, @RequestParam(required = false) @Nullable String pin) {
        return picking.product(slug, pin);
    }

    /** A browser without a cart has none, and is not given a cookie for asking. */
    @GetMapping("/cart/picks")
    Picks cartPicks(HttpServletRequest request, @RequestParam(required = false) @Nullable String pin) {
        return picking.cart(shoppers.known(request).orElse(null), pin);
    }
}

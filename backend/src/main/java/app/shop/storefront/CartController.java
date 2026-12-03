package app.shop.storefront;

import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import app.shop.cart.Carts;
import app.shop.platform.Refused;
import app.shop.storefront.Views.CartPage;
import app.shop.storefront.Views.Lists;
import app.shop.wishlist.Wishes;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The cart of the browser that asks: of its account when it is signed in, else of its guest. "pin" is the PIN code the
 * shopper has chosen, if any.
 */
@RestController
@RequestMapping("/api/shop/cart")
class CartController {

    private final Carts carts;
    private final Storefront storefront;
    private final Shoppers shoppers;
    private final Wishes wishes;

    /**
     * How many of one thing are to be in the cart; 0 takes it out. "key" is new for every change and the same when a
     * change is sent again, so that it counts once.
     */
    record CartChange(@Nullable Integer quantity, @Nullable UUID key) {}

    CartController(Carts carts, Storefront storefront, Shoppers shoppers, Wishes wishes) {
        this.carts = carts;
        this.storefront = storefront;
        this.shoppers = shoppers;
        this.wishes = wishes;
    }

    @GetMapping
    CartPage cart(HttpServletRequest request, @RequestParam(required = false) @Nullable String pin) {
        return storefront.cart(shoppers.known(request).orElse(null), pin);
    }

    @PutMapping("/{variant}")
    CartPage set(@PathVariable long variant, @RequestBody CartChange change,
            @RequestParam(required = false) @Nullable String pin, HttpServletRequest request,
            HttpServletResponse response) {
        var quantity = change.quantity();
        var key = change.key();
        if (quantity == null || key == null) {
            throw new Refused("quantity", "A change says how many, and has a key of its own.");
        }
        var owner = shoppers.owner(request, response);
        return storefront.cart(owner, carts.set(owner, variant, quantity, key), pin);
    }

    /** "Save for later": "quantity" of a thing leave the cart, 1 if it is not said, and it is saved with its size. */
    @PostMapping("/{variant}/to-wishlist")
    Lists toWishlist(@PathVariable long variant, @RequestBody CartChange change,
            @RequestParam(required = false) @Nullable String pin, HttpServletRequest request,
            HttpServletResponse response) {
        var key = change.key();
        if (key == null) {
            throw new Refused("quantity", "A move has a key of its own.");
        }
        var owner = shoppers.owner(request, response);
        var quantity = change.quantity();
        var list = wishes.fromCart(owner, variant, quantity == null ? 1 : quantity, key);
        return new Lists(storefront.cart(owner, carts.of(owner), pin), storefront.wishlist(list));
    }
}

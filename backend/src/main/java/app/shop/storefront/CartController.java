package app.shop.storefront;

import java.time.Clock;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import app.shop.cart.Carts;
import app.shop.coupon.Coupons;
import app.shop.customer.Networks;
import app.shop.platform.Refused;
import app.shop.storefront.Views.CartPage;
import app.shop.storefront.Views.Lists;
import app.shop.wishlist.Wishes;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.DeleteMapping;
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

    /** How many coupon codes that are refused are looked at in an hour: from one network, around it, and from all. */
    static final int MISSES_FROM_ONE_PLACE = 20;
    static final int MISSES_FROM_AROUND = 100;
    static final int MISSES_IN_ALL = 3_000;

    private final Carts carts;
    private final Storefront storefront;
    private final Shoppers shoppers;
    private final Wishes wishes;
    private final Coupons coupons;
    private final PerNetwork couponMisses;

    /**
     * How many of one thing are to be in the cart; 0 takes it out. "key" is new for every change and the same when a
     * change is sent again, so that it counts once.
     */
    record CartChange(@Nullable Integer quantity, @Nullable UUID key) {}

    /** The code of a coupon, as the shopper typed it. */
    record CouponCode(@Nullable String code) {}

    CartController(Carts carts, Storefront storefront, Shoppers shoppers, Wishes wishes, Coupons coupons,
            Networks networks, Clock clock) {
        this.carts = carts;
        this.storefront = storefront;
        this.shoppers = shoppers;
        this.wishes = wishes;
        this.coupons = coupons;
        this.couponMisses = new PerNetwork(networks, clock, MISSES_FROM_ONE_PLACE, MISSES_FROM_AROUND, MISSES_IN_ALL);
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

    /**
     * Puts a coupon into the cart, in the place of the one it had: refused when there is no such code, or when it
     * cannot be used now. A coupon that asks for more things stays, and the cart says how much more. Only so many
     * codes that are refused are looked at in an hour from one network, so that nobody finds codes by trying them.
     */
    @PutMapping("/coupon")
    CartPage coupon(@RequestBody CouponCode typed, @RequestParam(required = false) @Nullable String pin,
            HttpServletRequest request, HttpServletResponse response) {
        var code = typed.code();
        if (code == null || code.isBlank()) {
            throw new Refused("coupon", "Type the code of your coupon.");
        }
        var address = request.getRemoteAddr();
        if (couponMisses.full(address)) {
            throw new Refused("coupon", "Too many coupon codes were tried from your internet connection this hour."
                    + " Please try again later.");
        }
        Coupons.Coupon coupon;
        try {
            coupon = coupons.usable(code, shoppers.session(request).map(s -> s.phone().number()).orElse(null),
                    shoppers.known(request).orElse(null));
        } catch (Refused refused) {
            couponMisses.tooMany(address);
            throw refused;
        }
        var owner = shoppers.owner(request, response);
        return storefront.cart(owner, carts.coupon(owner, coupon.code()), pin);
    }

    /** Takes the coupon out of the cart. */
    @DeleteMapping("/coupon")
    CartPage dropCoupon(@RequestParam(required = false) @Nullable String pin, HttpServletRequest request) {
        var owner = shoppers.known(request);
        return owner.isEmpty() ? storefront.cart(null, pin)
                : storefront.cart(owner.get(), carts.coupon(owner.get(), null), pin);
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

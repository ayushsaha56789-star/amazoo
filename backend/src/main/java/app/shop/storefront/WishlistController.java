package app.shop.storefront;

import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import app.shop.cart.Carts;
import app.shop.catalogue.Catalogue;
import app.shop.platform.Refused;
import app.shop.storefront.Views.Lists;
import app.shop.storefront.Views.WishlistPage;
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
 * The wishlist of the browser that asks: of its account when it is signed in, else of its guest. A thing in it is a
 * product, by its web name, in one colour.
 */
@RestController
@RequestMapping("/api/shop/wishlist")
class WishlistController {

    private final Wishes wishes;
    private final Carts carts;
    private final Catalogue catalogue;
    private final Storefront storefront;
    private final Shoppers shoppers;

    /**
     * Whether a product in one colour is saved, with its size if one is chosen. "key" is new for every change and the
     * same when a change is sent again, so that it counts once.
     */
    record WishChange(@Nullable String colour, @Nullable String size, @Nullable Boolean saved, @Nullable UUID key) {}

    /** "quantity" of a saved thing go into the cart, 1 if it is not said; a thing that comes in sizes needs its size. */
    record Move(@Nullable String colour, @Nullable String size, @Nullable Integer quantity, @Nullable UUID key) {}

    WishlistController(Wishes wishes, Carts carts, Catalogue catalogue, Storefront storefront, Shoppers shoppers) {
        this.wishes = wishes;
        this.carts = carts;
        this.catalogue = catalogue;
        this.storefront = storefront;
        this.shoppers = shoppers;
    }

    @GetMapping
    WishlistPage wishlist(HttpServletRequest request) {
        return storefront.wishlist(shoppers.known(request).orElse(null));
    }

    @PutMapping("/{slug}")
    WishlistPage save(@PathVariable String slug, @RequestBody WishChange change, HttpServletRequest request,
            HttpServletResponse response) {
        var colour = change.colour();
        var saved = change.saved();
        var key = change.key();
        if (colour == null || saved == null || key == null) {
            throw new Refused("saved", "A change says which colour, whether it is saved, and has a key of its own.");
        }
        var owner = shoppers.owner(request, response);
        var product = catalogue.withSlug(slug);
        if (product.isEmpty() && !saved) {
            // what is gone from the shop is gone from every wishlist already
            return storefront.wishlist(wishes.of(owner));
        }
        long id = product.orElseThrow(() -> new Refused("product", "This is not sold any more.")).id();
        return storefront.wishlist(wishes.set(owner, id, colour, sizeOf(change.size()), saved, key));
    }

    @PostMapping("/{slug}/to-cart")
    Lists toCart(@PathVariable String slug, @RequestBody Move move,
            @RequestParam(required = false) @Nullable String pin, HttpServletRequest request,
            HttpServletResponse response) {
        var colour = move.colour();
        var key = move.key();
        if (colour == null || key == null) {
            throw new Refused("colour", "A move says which colour, and has a key of its own.");
        }
        var owner = shoppers.owner(request, response);
        long id = catalogue.withSlug(slug).orElseThrow(() -> new Refused("product", "This is not sold any more.")).id();
        var quantity = move.quantity();
        var list = wishes.toCart(owner, id, colour, sizeOf(move.size()), quantity == null ? 1 : quantity, key);
        return new Lists(storefront.cart(owner, carts.of(owner), pin), storefront.wishlist(list));
    }

    private static String sizeOf(@Nullable String size) {
        return size == null ? "" : size;
    }
}

package app.shop.storefront;

import java.util.ArrayList;
import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;

import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.storefront.Views.ListSharing;
import app.shop.storefront.Views.SharedList;
import app.shop.storefront.Views.SharedThing;
import app.shop.wishlist.Shares;
import app.shop.wishlist.Wishes;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sharing a wishlist. Its owner, signed in, makes a link and may give the list a name; whoever has the link sees the
 * things on it at today's prices and can put them into a cart of their own, but never sees who made it. Stopping ends
 * the link for good.
 */
@RestController
class WishlistShareController {

    static final String GONE = "This list is not shared any more.";

    private static final ListSharing NOT_SHARED = new ListSharing(false, null, "", null);

    /** "shared" says whether the wishlist is shared; "title" is the name the list shows, none if it is left out. */
    record ListSharingChange(@Nullable Boolean shared, @Nullable String title) {}

    private final Shares shares;
    private final Wishes wishes;
    private final Storefront storefront;
    private final Shoppers shoppers;

    WishlistShareController(Shares shares, Wishes wishes, Storefront storefront, Shoppers shoppers) {
        this.shares = shares;
        this.wishes = wishes;
        this.storefront = storefront;
        this.shoppers = shoppers;
    }

    /** Whether the wishlist of the shopper is shared. A guest has nothing shared. */
    @GetMapping("/api/shop/wishlist-share")
    ListSharing sharing(HttpServletRequest request) {
        return shoppers.session(request).map(session -> sharing(shares.of(session.owner()))).orElse(NOT_SHARED);
    }

    /** Shares the wishlist of the shopper, gives it another name, or stops sharing it. */
    @PutMapping("/api/shop/wishlist-share")
    ListSharing changeSharing(@RequestBody ListSharingChange change, HttpServletRequest request) {
        var shared = change.shared();
        if (shared == null) {
            throw new Refused("shared", "A change says whether the list is shared.");
        }
        var owner = shoppers.session(request)
                .orElseThrow(() -> new Refused("phone", "Please sign in first: a list is shared from an account."))
                .owner();
        if (shared) {
            return sharing(Optional.of(shares.share(owner, change.title())));
        }
        shares.stop(owner);
        return NOT_SHARED;
    }

    /** The list a link shows, to anybody: the things that are still sold. */
    @GetMapping("/api/shop/lists/{token}")
    SharedList shared(@PathVariable String token) {
        var share = shares.byToken(token).orElseThrow(() -> new NotFound(GONE));
        var things = new ArrayList<SharedThing>();
        for (var row : storefront.wishlist(wishes.of(share.owner())).rows()) {
            var price = row.price();
            if (price != null) {
                things.add(new SharedThing(row.slug(), row.name(), row.colour(), row.size(), row.picture(),
                        row.variant(), price, row.left(), row.stand()));
            }
        }
        return new SharedList(share.title(), things.size(), things);
    }

    static ListSharing sharing(Optional<Shares.Share> share) {
        return share.map(s -> new ListSharing(true, s.token(), s.title(), s.since())).orElse(NOT_SHARED);
    }
}

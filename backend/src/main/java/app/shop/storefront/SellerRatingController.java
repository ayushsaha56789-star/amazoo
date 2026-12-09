package app.shop.storefront;

import java.time.Instant;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import app.shop.customer.Sessions.Session;
import app.shop.platform.Refused;
import app.shop.sellers.SellerRatings;

import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Rating the other sellers of the shop. A signed-in shopper who received something they ordered from a seller rates
 * them with 1 to 5 stars, changes it, or takes it back. Shoppers see only how many rated a seller and the average, on
 * the seller's page and next to their products.
 */
@RestController
@RequestMapping("/api/shop/ratings")
class SellerRatingController {

    /**
     * A seller the shopper received something from: the name shoppers see, when the latest such order was placed, and
     * the shopper's stars, when they rated them.
     */
    record SellerToRate(long seller, String name, Instant ordered, @Nullable Integer stars) {}

    /** From 1 to 5 stars. */
    record RatingForm(@Nullable Integer stars) {}

    private final SellerRatings ratings;
    private final Shoppers shoppers;

    SellerRatingController(SellerRatings ratings, Shoppers shoppers) {
        this.ratings = ratings;
        this.shoppers = shoppers;
    }

    /** The sellers the shopper may rate, the latest order first, with their stars. A guest has none. */
    @GetMapping
    List<SellerToRate> sellersToRate(HttpServletRequest request) {
        return shoppers.session(request).map(this::toRate).orElse(List.of());
    }

    /** Rates the seller, or changes the rating. */
    @PutMapping(path = "/{seller:[0-9]{1,18}}", consumes = MediaType.APPLICATION_JSON_VALUE)
    SellerToRate rateSeller(@PathVariable long seller, @RequestBody RatingForm form, HttpServletRequest request) {
        var session = signedIn(request);
        return view(ratings.rate(session.customer(), session.phone().number(), seller, form.stars()));
    }

    /** Takes the rating back. Pressed twice, it is taken back once. */
    @DeleteMapping("/{seller:[0-9]{1,18}}")
    List<SellerToRate> unrateSeller(@PathVariable long seller, HttpServletRequest request) {
        var session = signedIn(request);
        ratings.remove(session.customer(), seller);
        return toRate(session);
    }

    private List<SellerToRate> toRate(Session session) {
        return ratings.toRate(session.customer(), session.phone().number()).stream()
                .map(SellerRatingController::view).toList();
    }

    private static SellerToRate view(SellerRatings.ToRate t) {
        return new SellerToRate(t.seller(), t.name(), t.ordered(), t.stars());
    }

    private Session signedIn(HttpServletRequest request) {
        return shoppers.session(request).orElseThrow(() -> new Refused("phone",
                "Please sign in first, with the mobile number of your order."));
    }
}

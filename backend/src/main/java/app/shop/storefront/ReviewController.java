package app.shop.storefront;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import app.shop.catalogue.Catalogue;
import app.shop.catalogue.Product;
import app.shop.customer.Sessions.Session;
import app.shop.media.Photo;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.reviews.Reviews;
import app.shop.storefront.Views.Picture;

import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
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
 * Reviews from real buyers. Everybody reads the shown reviews of a product. A signed-in shopper whose order with the
 * product was delivered writes one review of it, changes it, adds up to 4 photos, or deletes it; each new or changed
 * review waits until a person of the shop looked at it.
 */
@RestController
@RequestMapping("/api/shop")
class ReviewController {

    /** The shown reviews of a product in numbers: how many, their average stars, and how many of each, 5 first. */
    record ReviewSummary(int reviews, double average, List<StarCount> counts) {}

    record StarCount(int stars, int reviews) {}

    /**
     * A review as everybody sees it: what the shopper bought (its colour and size, either may be empty), when they
     * wrote it last, their photos, and the shop's answer, when there is one.
     */
    record ReviewCard(long id, int stars, String title, String words, String name, String colour, String size,
            Instant at, List<Picture> photos, String answer, @Nullable Instant answeredAt) {}

    /** A page of the shown reviews of a product, newest first; "stars" when only those with so many stars. */
    record ReviewsPage(ReviewSummary summary, List<ReviewCard> reviews, int page, int pages, @Nullable Integer stars) {}

    /**
     * A review as its shopper sees it, also while it waits or is not shown: then "reason" says why, in a sentence they
     * can act on.
     */
    record MyReview(String slug, String product, @Nullable Picture picture, int stars, String title, String words,
            String name, String colour, String size, Reviews.ReviewState state, @Nullable String reason,
            Instant writtenAt, Instant changedAt, List<Picture> photos, String answer, @Nullable Instant answeredAt) {}

    /** A product the shopper received and has not reviewed yet. */
    record ReviewToWrite(String slug, String product, @Nullable Picture picture) {}

    /** The reviews of the account, the latest change first, and what it can still review. A guest has none. */
    record MyReviews(List<ReviewToWrite> toWrite, List<MyReview> written) {}

    /**
     * What the page to write a review of a product needs: what the shopper bought, the name to show above a new
     * review, their review when there is one, the rules the shop checks it by, and "notYet" when they cannot write
     * one, such as before the product was delivered to them.
     */
    record ReviewStart(String slug, String product, @Nullable Picture picture, String colour, String size,
            String name, @Nullable MyReview review, @Nullable String notYet, List<String> rules, int mostPhotos,
            int longestTitle, int longestWords, int longestName) {}

    /** Stars from 1 to 5, a title and words if the shopper likes, and the name to show above the review. */
    record ReviewForm(@Nullable Integer stars, @Nullable String title, @Nullable String words, @Nullable String name) {}

    static final String NOT_YET = "You can review a product once it was delivered to you.";

    /** What a review is checked by, as the shop publishes it. */
    static final List<String> RULES = List.of(
            "A person of the shop reads every review before it shows, and every change of it.",
            "We show good and bad reviews alike, and never change the words.",
            "We do not show a review only when:");

    private final Reviews reviews;
    private final Catalogue catalogue;
    private final Storefront storefront;
    private final Shoppers shoppers;

    ReviewController(Reviews reviews, Catalogue catalogue, Storefront storefront, Shoppers shoppers) {
        this.reviews = reviews;
        this.catalogue = catalogue;
        this.storefront = storefront;
        this.shoppers = shoppers;
    }

    /** The shown reviews of a product, newest first; "stars" 1 to 5 shows only those. */
    @GetMapping("/products/{slug}/reviews")
    ReviewsPage productReviews(@PathVariable String slug, @RequestParam(required = false) @Nullable Integer stars,
            @RequestParam(defaultValue = "1") int page) {
        var product = catalogue.live(slug).orElseThrow(() -> new NotFound("This product is not in the shop any more."));
        var only = stars != null && stars >= 1 && stars <= 5 ? stars : null;
        var shown = reviews.shown(product.id(), only, page);
        var summary = shown.summary();
        return new ReviewsPage(new ReviewSummary(summary.reviews(), summary.average(),
                summary.counts().stream().map(c -> new StarCount(c.stars(), c.reviews())).toList()),
                shown.reviews().stream().map(r -> new ReviewCard(r.id(), r.stars(), r.title(), r.words(), r.name(),
                        r.colour(), r.size(), r.at(), photos(r.photos(), r.name()), r.answer(), r.answeredAt()))
                        .toList(),
                shown.page(), shown.pages(), only);
    }

    /** The reviews of the account, and the products it received and has not reviewed yet. */
    @GetMapping("/reviews")
    MyReviews myReviews(HttpServletRequest request) {
        return shoppers.session(request).map(this::mine).orElse(new MyReviews(List.of(), List.of()));
    }

    /** Everything to write the review of a product, or change it. */
    @GetMapping("/reviews/{slug}")
    ReviewStart reviewStart(@PathVariable String slug, HttpServletRequest request) {
        var session = signedIn(request);
        var product = product(slug);
        var bought = reviews.bought(session.customer(), session.phone().number(), product.id());
        var review = reviews.mine(session.customer(), product.id());
        var variant = bought.map(Reviews.Bought::variant).orElse(firstVariant(product));
        var picture = variant == null ? null : storefront.pictures(List.of(variant)).get(variant);
        var name = review.map(Reviews.Mine::name).or(() -> bought.map(Reviews.Bought::shownName)).orElse("");
        var rules = new java.util.ArrayList<>(RULES);
        Arrays.stream(Reviews.HideReason.values()).map(r -> "• " + r.words()).forEach(rules::add);
        return new ReviewStart(product.slug(), product.name(), picture, bought.map(Reviews.Bought::colour).orElse(""),
                bought.map(Reviews.Bought::size).orElse(""), name, review.map(r -> my(product, r)).orElse(null),
                bought.isPresent() || review.isPresent() ? null : NOT_YET, List.copyOf(rules), Reviews.MOST_PHOTOS,
                Reviews.LONGEST_TITLE, Reviews.LONGEST_WORDS, Reviews.LONGEST_NAME);
    }

    /** Writes the review, or changes it: it waits for a person of the shop again, unless nothing changed. */
    @PutMapping("/reviews/{slug}")
    MyReview writeReview(@PathVariable String slug, @RequestBody ReviewForm form, HttpServletRequest request) {
        var session = signedIn(request);
        var product = product(slug);
        return my(product, reviews.write(session.customer(), session.phone().number(), product.id(), form.stars(),
                form.title(), form.words(), form.name()));
    }

    /** Deletes the review with its photos. Pressed twice, it is deleted once. */
    @DeleteMapping("/reviews/{slug}")
    MyReviews deleteReview(@PathVariable String slug, HttpServletRequest request) {
        var session = signedIn(request);
        reviews.delete(session.customer(), product(slug).id());
        return mine(session);
    }

    /**
     * Adds a photo to the review: a JPG, PNG or WebP of at least 600 pixels a side, sent as it is (the browser makes a
     * large photo smaller first). What the camera wrote into the file, such as where it was taken, is not kept.
     */
    @PostMapping(path = "/reviews/{slug}/photos",
            consumes = {MediaType.IMAGE_JPEG_VALUE, MediaType.IMAGE_PNG_VALUE, "image/webp"})
    MyReview addReviewPhoto(@PathVariable String slug, @RequestBody byte[] file, HttpServletRequest request) {
        var session = signedIn(request);
        var product = product(slug);
        return my(product, reviews.addPhoto(session.customer(), product.id(), file));
    }

    /** Takes a photo away from the review. Pressed twice, it is taken once. */
    @DeleteMapping("/reviews/{slug}/photos/{photo}")
    MyReview removeReviewPhoto(@PathVariable String slug, @PathVariable UUID photo, HttpServletRequest request) {
        var session = signedIn(request);
        var product = product(slug);
        return my(product, reviews.removePhoto(session.customer(), product.id(), photo));
    }

    private MyReviews mine(Session session) {
        var written = reviews.allMine(session.customer());
        var waiting = reviews.toReview(session.customer(), session.phone().number());
        var ids = new java.util.LinkedHashSet<Long>(waiting);
        written.forEach(r -> ids.add(r.product()));
        var products = new java.util.HashMap<Long, Product>();
        catalogue.products(List.copyOf(ids)).forEach(p -> products.put(p.id(), p));
        var variants = products.values().stream().map(ReviewController::firstVariant)
                .filter(java.util.Objects::nonNull).toList();
        var pictures = storefront.pictures(variants);
        var toWrite = waiting.stream().map(products::get).filter(java.util.Objects::nonNull)
                .map(p -> new ReviewToWrite(p.slug(), p.name(), pictureOf(p, pictures))).toList();
        var mine = written.stream().filter(r -> products.containsKey(r.product()))
                .map(r -> my(products.get(r.product()), r, pictureOf(products.get(r.product()), pictures))).toList();
        return new MyReviews(toWrite, mine);
    }

    private MyReview my(Product product, Reviews.Mine r) {
        var variant = firstVariant(product);
        var pictures = variant == null ? java.util.Map.<Long, Picture>of() : storefront.pictures(List.of(variant));
        return my(product, r, pictureOf(product, pictures));
    }

    private static MyReview my(Product product, Reviews.Mine r, @Nullable Picture picture) {
        return new MyReview(product.slug(), product.name(), picture, r.stars(), r.title(), r.words(), r.name(),
                r.colour(), r.size(), r.state(), r.reason() == null ? null : r.reason().words(), r.writtenAt(),
                r.changedAt(), photos(r.photos(), r.name()), r.answer(), r.answeredAt());
    }

    private static @Nullable Picture pictureOf(Product product, java.util.Map<Long, Picture> pictures) {
        var variant = firstVariant(product);
        return variant == null ? null : pictures.get(variant);
    }

    private static @Nullable Long firstVariant(Product product) {
        return product.variants().stream().findFirst().map(Product.Variant::id).orElse(null);
    }

    private static List<Picture> photos(List<Photo> photos, String name) {
        return photos.stream().map(p -> new Picture(p.id(), "Photo by " + name, p.tone(), p.width(), p.height(),
                p.widths())).toList();
    }

    /** A product of the shop, also one it does not sell any more: what was bought can be reviewed. */
    private Product product(String slug) {
        return catalogue.withSlug(slug).orElseThrow(() -> new NotFound("There is no such product."));
    }

    private Session signedIn(HttpServletRequest request) {
        return shoppers.session(request).orElseThrow(() -> new Refused("phone",
                "Please sign in first, with the mobile number of your order."));
    }
}

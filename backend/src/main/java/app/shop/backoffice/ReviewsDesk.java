package app.shop.backoffice;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.shop.backoffice.Forms.Image;
import app.shop.backoffice.ReviewsController.HideChoice;
import app.shop.backoffice.ReviewsController.ReviewQueue;
import app.shop.backoffice.ReviewsController.StaffReview;
import app.shop.catalogue.Catalogue;
import app.shop.catalogue.Product;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.reviews.Reviews;
import app.shop.staff.ActivityLog;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The reviews the staff read. Showing one, not showing one and the shop's answer are written to the log of the review;
 * the words themselves stay with the review, as the shopper wrote them.
 */
@Service
class ReviewsDesk {

    static final int PAGE = 50;
    private static final String MISSING = "There is no such review: its shopper may have deleted it.";
    private static final List<HideChoice> REASONS = Arrays.stream(Reviews.HideReason.values())
            .map(r -> new HideChoice(r, r.words())).toList();

    private final Reviews reviews;
    private final Catalogue catalogue;
    private final ActivityLog log;

    ReviewsDesk(Reviews reviews, Catalogue catalogue, ActivityLog log) {
        this.reviews = reviews;
        this.catalogue = catalogue;
        this.log = log;
    }

    ReviewQueue queue(Reviews.ReviewState state, int page) {
        int at = Math.max(1, page);
        var listed = reviews.listed(state, (at - 1) * PAGE, PAGE);
        int pages = Math.max(1, (listed.total() + PAGE - 1) / PAGE);
        var products = products(listed.reviews().stream().map(Reviews.Checked::product).toList());
        return new ReviewQueue(state, listed.reviews().stream().map(r -> staff(r, products)).toList(), listed.total(),
                at, pages, listed.waiting(), REASONS);
    }

    StaffReview one(long id) {
        var review = reviews.one(id).orElseThrow(() -> new NotFound(MISSING));
        return staff(review, products(List.of(review.product())));
    }

    @Transactional
    StaffReview show(long id, int version, long staff) {
        var before = reviews.one(id).orElseThrow(() -> new NotFound(MISSING));
        var review = reviews.show(id, version, staff);
        var shown = staff(review, products(List.of(review.product())));
        // pressed twice, it was shown once
        if (before.state() != Reviews.ReviewState.SHOWN) {
            log.write("review", id, "Showed the review of " + shown.product() + " by " + shown.name() + ".");
        }
        return shown;
    }

    @Transactional
    StaffReview hide(long id, int version, Reviews.@Nullable HideReason reason, long staff) {
        if (reason == null) {
            throw new Refused("reason", "Please choose why the review is not shown.");
        }
        var before = reviews.one(id).orElseThrow(() -> new NotFound(MISSING));
        var review = reviews.hide(id, version, staff, reason);
        var hidden = staff(review, products(List.of(review.product())));
        if (before.state() != Reviews.ReviewState.HIDDEN || before.reason() != reason) {
            log.write("review", id, "Did not show the review of " + hidden.product() + " by " + hidden.name()
                    + ". Why: " + reason.words());
        }
        return hidden;
    }

    @Transactional
    StaffReview answer(long id, @Nullable String words, long staff) {
        var before = reviews.one(id).orElseThrow(() -> new NotFound(MISSING));
        var review = reviews.answer(id, staff, words);
        var answered = staff(review, products(List.of(review.product())));
        if (!before.answer().equals(review.answer())) {
            log.write("review", id, (review.answer().isEmpty() ? "Took away the answer under the review of "
                    : before.answer().isEmpty() ? "Answered the review of " : "Changed the answer under the review of ")
                    + answered.product() + " by " + answered.name() + ".");
        }
        return answered;
    }

    private Map<Long, Product> products(Collection<Long> ids) {
        var found = new HashMap<Long, Product>();
        catalogue.products(List.copyOf(new java.util.LinkedHashSet<>(ids))).forEach(p -> found.put(p.id(), p));
        return found;
    }

    private static StaffReview staff(Reviews.Checked r, Map<Long, Product> products) {
        var product = products.get(r.product());
        var name = product == null ? "" : product.name();
        var slug = product == null ? "" : product.slug();
        var photos = r.photos().stream().map(p -> new Image(p.id(), "Photo by " + r.name(), p.tone(), p.width(),
                p.height(), p.widths())).toList();
        return new StaffReview(r.id(), name, slug, r.version(), r.stars(), r.title(), r.words(), r.name(), r.colour(),
                r.size(), r.state(), r.reason(), r.reason() == null ? null : r.reason().words(), r.writtenAt(),
                r.changedAt(), r.checkedBy(), r.checkedAt(), r.answer(), r.answeredBy(), r.answeredAt(), photos);
    }
}

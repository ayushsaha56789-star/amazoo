package app.shop.backoffice;

import java.time.Instant;
import java.util.List;

import app.shop.backoffice.Forms.Image;
import app.shop.reviews.Reviews;
import app.shop.staff.Person;

import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reviews from buyers, for who answers shoppers. Every new or changed review waits here until a person of the shop
 * read it; then it shows, or it does not for one of the reasons the shop publishes. Nobody changes the words, and a low
 * rating is never a reason. The shop may answer under a review. Every decision is written to the log.
 */
@RestController
@RequestMapping("/api/admin/reviews")
class ReviewsController {

    /**
     * A review as the staff read it, with the product it is about. "version" goes back with show and hide, so a change
     * the shopper made in the moment between is never shown unread. "reasonWords" is why it is not shown, as the
     * shopper reads it.
     */
    record StaffReview(long id, String product, String slug, int version, int stars, String title, String words,
            String name, String colour, String size, Reviews.ReviewState state, Reviews.@Nullable HideReason reason,
            @Nullable String reasonWords, Instant writtenAt, Instant changedAt, @Nullable String checkedBy,
            @Nullable Instant checkedAt, String answer, @Nullable String answeredBy, @Nullable Instant answeredAt,
            List<Image> photos) {}

    /** A reason not to show a review, as the shop publishes it. */
    record HideChoice(Reviews.HideReason reason, String words) {}

    /**
     * A page of the reviews in one state: the waiting ones the longest waiting first, the others the latest checked
     * first. "waiting" is how many wait of all; "reasons" are the only ones there are not to show a review.
     */
    record ReviewQueue(Reviews.ReviewState state, List<StaffReview> reviews, int total, int page, int pages,
            int waiting, List<HideChoice> reasons) {}

    /** The version of the review that was read, and to hide it, the reason why. */
    record ReviewCheck(int version, Reviews.@Nullable HideReason reason) {}

    /** The shop's answer under a review: empty words take it away. */
    record ReviewAnswer(@Nullable String words) {}

    private final ReviewsDesk desk;

    ReviewsController(ReviewsDesk desk) {
        this.desk = desk;
    }

    /** The reviews that wait, or with "state" those shown or not shown. */
    @GetMapping
    ReviewQueue reviewQueue(@RequestParam(defaultValue = "WAITING") Reviews.ReviewState state,
            @RequestParam(defaultValue = "1") int page) {
        return desk.queue(state, page);
    }

    @GetMapping("/{id}")
    StaffReview staffReview(@PathVariable long id) {
        return desk.one(id);
    }

    /** Shows the version of the review that was read. Pressed twice, it is shown once. */
    @PostMapping("/{id}/show")
    StaffReview showReview(@PathVariable long id, @RequestBody ReviewCheck check,
            @AuthenticationPrincipal Person person) {
        return desk.show(id, check.version(), person.id());
    }

    /** Does not show the version of the review that was read, for one of the published reasons. */
    @PostMapping("/{id}/hide")
    StaffReview hideReview(@PathVariable long id, @RequestBody ReviewCheck check,
            @AuthenticationPrincipal Person person) {
        return desk.hide(id, check.version(), check.reason(), person.id());
    }

    /** The shop's answer under the review, shown with it; empty words take it away. */
    @PostMapping("/{id}/answer")
    StaffReview answerReview(@PathVariable long id, @RequestBody ReviewAnswer answer,
            @AuthenticationPrincipal Person person) {
        return desk.answer(id, answer.words(), person.id());
    }
}

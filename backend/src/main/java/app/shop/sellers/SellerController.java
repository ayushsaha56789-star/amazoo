package app.shop.sellers;

import java.time.Instant;

import app.shop.customer.Phone;
import app.shop.platform.NotFound;
import app.shop.staff.Person;

import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The seller's own page on the admin website: the details the shop keeps, with only the end of the bank account, and
 * how shoppers reach the seller, which the seller writes themselves.
 */
@RestController
class SellerController {

    /**
     * "mobile" as people read it: +91 98765 43210. "bankLast4" are the last 4 digits of the account number. "contact"
     * is how shoppers reach the seller, empty until the seller writes it: until then nothing of theirs is on sale.
     * "rating" is how buyers rate them, as shoppers see it: how many, and the average stars.
     */
    record SellerAccount(Sellers.SellerStatus status, String shownName, String businessName, String contactName,
            String mobile, String email, String pan, String gstin, String address, String town, String state,
            String pin, String holder, String bankLast4, String ifsc, Instant appliedAt, @Nullable Instant approvedAt,
            Sellers.@Nullable Contact contact, SellerRatings.Rating rating) {}

    private final Sellers sellers;
    private final SellerRatings ratings;

    SellerController(Sellers sellers, SellerRatings ratings) {
        this.sellers = sellers;
        this.ratings = ratings;
    }

    @GetMapping("/api/seller/me")
    SellerAccount me(@AuthenticationPrincipal Person person) {
        var s = sellers.ofAccount(person.id()).orElseThrow(() -> new NotFound("This account belongs to no seller."));
        return new SellerAccount(s.status(), s.shownName(), s.businessName(), s.contactName(),
                new Phone(s.mobile()).shown(), s.email(), s.pan(), s.gstin(), s.address(), s.town(), s.state(), s.pin(),
                s.holder(), s.bankLast4(), s.ifsc(), s.createdAt(), s.decidedAt(),
                sellers.contact(person.id()).orElse(null),
                s.sellerId() == null ? new SellerRatings.Rating(0, 0) : ratings.of(s.sellerId()));
    }

    /** The seller writes how shoppers reach them; the server says what is wrong field by field. */
    @PutMapping("/api/seller/me/contact")
    Sellers.Contact contact(@AuthenticationPrincipal Person person, @RequestBody Sellers.ContactForm form) {
        return sellers.writeContact(person.id(), form);
    }
}

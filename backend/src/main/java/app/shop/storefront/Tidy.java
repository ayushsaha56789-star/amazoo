package app.shop.storefront;

import app.shop.cart.Carts;
import app.shop.customer.Codes;
import app.shop.wishlist.Wishes;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Once an hour, what the shop keeps only for a while goes, as the privacy page says: the carts and wishlists of guests
 * that nobody changed for 30 days, and the codes after a day. The tests tidy when they choose to (shop.tidy.cron=-).
 */
@Component
class Tidy {

    private final Carts carts;
    private final Wishes wishes;
    private final Codes codes;

    Tidy(Carts carts, Wishes wishes, Codes codes) {
        this.carts = carts;
        this.wishes = wishes;
        this.codes = codes;
    }

    @Scheduled(cron = "${shop.tidy.cron:0 7 * * * *}")
    void tidy() {
        // the wishlists first: a move between the two takes the wishlist and then the cart
        wishes.tidy();
        carts.tidy();
        codes.tidy();
    }
}

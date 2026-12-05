package app.shop.storefront;

import app.shop.cart.Carts;
import app.shop.customer.Codes;
import app.shop.customer.Customers;
import app.shop.platform.Refused;
import app.shop.wishlist.Wishes;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Once an hour, what the shop keeps only for a while goes, as the privacy page says: the carts and wishlists of guests
 * that nobody changed for 30 days, and the codes after a day. A deleted account that is back, as an older backup was
 * brought back, goes again. The tests tidy when they choose to (shop.tidy.cron=-).
 */
@Component
class Tidy {

    private final Carts carts;
    private final Wishes wishes;
    private final Codes codes;
    private final Customers customers;
    private final Leaving leaving;

    Tidy(Carts carts, Wishes wishes, Codes codes, Customers customers, Leaving leaving) {
        this.carts = carts;
        this.wishes = wishes;
        this.codes = codes;
        this.customers = customers;
        this.leaving = leaving;
    }

    @Scheduled(cron = "${shop.tidy.cron:0 7 * * * *}")
    void tidy() {
        // the wishlists first: a move between the two takes the wishlist and then the cart
        wishes.tidy();
        carts.tidy();
        codes.tidy();
        for (var customer : customers.back()) {
            try {
                leaving.again(customer);
            } catch (Refused stillGoing) {
                // an order or a return of it is under way: the next hour tries again
            }
        }
    }
}

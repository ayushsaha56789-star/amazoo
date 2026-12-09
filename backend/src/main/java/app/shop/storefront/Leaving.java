package app.shop.storefront;

import java.util.UUID;

import app.shop.cart.Carts;
import app.shop.complaints.Complaints;
import app.shop.customer.Customers;
import app.shop.customer.Sessions.Session;
import app.shop.messages.Outbox;
import app.shop.orders.Orders;
import app.shop.orders.Returns;
import app.shop.platform.Refused;
import app.shop.sellers.Sellers;
import app.shop.staff.ActivityLog;
import app.shop.wishlist.Wishes;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A shopper deletes their account, once nothing of it is under way any more (phase 5B-2). What the law asks the shop
 * to keep stays: their orders with the invoices, returns, refunds and cash, for about 8 years, set apart so that the
 * shop never shows them to a shopper again, not even to somebody who gets the same mobile number later. Everything
 * else goes at once: the account with what its shopper agreed to, the browsers it is signed in on, its alerts and
 * complaints, its cart and wishlist, its applications to sell on the shop that wait or were refused, and the texts and
 * emails to its number. The application of a seller who was approved stays, as the shop's record of whom it worked
 * with. The codes the number was sent stay their
 * one day, so that deleting an account cannot undo the limits on them.
 */
@Service
class Leaving {

    static final String COMPLAINT_OPEN = "A complaint of yours is still open. You can delete your account once it is"
            + " closed.";

    /** What the log of the shop says about each order that is kept. */
    static final String KEPT = "Its shopper deleted their account: the order is kept for the law only, and no shopper"
            + " sees it any more.";

    private final Orders orders;
    private final Returns returns;
    private final Complaints complaints;
    private final Carts carts;
    private final Wishes wishes;
    private final Outbox outbox;
    private final Customers customers;
    private final ActivityLog log;
    private final Sellers sellers;

    Leaving(Orders orders, Returns returns, Complaints complaints, Carts carts, Wishes wishes, Outbox outbox,
            Customers customers, ActivityLog log, Sellers sellers) {
        this.orders = orders;
        this.returns = returns;
        this.complaints = complaints;
        this.carts = carts;
        this.wishes = wishes;
        this.outbox = outbox;
        this.customers = customers;
        this.log = log;
        this.sellers = sellers;
    }

    /** Refused while an order of the account is on its way, or a return or a complaint of it is not over yet. */
    void check(Session session) {
        var phone = session.phone().number();
        if (orders.onItsWay(session.customer(), phone)) {
            throw new Refused("account", Orders.STILL_COMING);
        }
        if (returns.open(session.customer(), phone)) {
            throw new Refused("account", Returns.STILL_OPEN);
        }
        if (complaints.open(session.customer())) {
            throw new Refused("account", COMPLAINT_OPEN);
        }
    }

    /** Deletes the account of a shopper whose code was right. Says how many of their orders are kept for the law. */
    @Transactional
    int leave(Session session) {
        // the browsers of the account place no order meanwhile
        orders.lock(session.owner());
        check(session);
        return erase(session.customer(), session.phone().number(), session.owner());
    }

    /**
     * Deletes again an account that was deleted before, and is back as an older backup was brought back. Refused while
     * an order or a return of it is under way: the next try deletes it.
     */
    @Transactional
    int again(Customers.Customer customer) {
        orders.lock(customer.owner());
        return erase(customer.id(), customer.phone().number(), customer.owner());
    }

    private int erase(long customer, String phone, UUID owner) {
        var kept = orders.hide(customer, owner, phone);
        returns.forget(kept);
        wishes.forget(owner);
        carts.forget(owner);
        sellers.forget(phone);
        outbox.forget(phone);
        customers.forget(customer);
        kept.forEach(order -> log.write("order", order, KEPT));
        return kept.size();
    }
}

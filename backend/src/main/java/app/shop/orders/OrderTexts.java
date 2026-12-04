package app.shop.orders;

import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;

import app.shop.messages.Outbox;
import app.shop.orders.Orders.By;
import app.shop.orders.Orders.Order;
import app.shop.orders.Orders.Shipment;
import app.shop.orders.Orders.Undelivered;
import app.shop.orders.Returns.Return;
import app.shop.platform.Rupees;
import app.shop.settings.Settings;

import org.springframework.stereotype.Component;

/**
 * The texts a shopper gets as an order goes on: placed, on its way, out for delivery, delivered, not delivered or
 * cancelled; and as a return goes on. Each goes by email too when the account has an email address. Where the money of
 * a return goes is only ever said masked. What the staff wrote about a parcel that was not delivered is never sent:
 * only why, as the courier says.
 */
@Component
class OrderTexts {

    private static final String PURPOSE = "order";
    static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH);

    private final Outbox outbox;
    private final Settings settings;

    OrderTexts(Outbox outbox, Settings settings) {
        this.outbox = outbox;
        this.settings = settings;
    }

    void placed(Order o) {
        send(o, "order " + o.shown() + " is placed. It arrives by " + DAY.format(o.arrivesOn()) + ". Please pay "
                + Rupees.of(o.total()) + " in cash when it comes.");
    }

    void shipped(Order o, Shipment s) {
        var follow = s.link() == null ? "" : " Follow it here: " + s.link();
        send(o, "order " + o.shown() + " is on its way with " + s.courier() + ", parcel number " + s.tracking() + "."
                + follow + " Please pay " + Rupees.of(o.total()) + " in cash when it comes.");
    }

    void out(Order o) {
        send(o, "order " + o.shown() + " is out for delivery today. Please keep " + Rupees.of(o.total())
                + " ready in cash.");
    }

    void delivered(Order o) {
        send(o, "order " + o.shown() + " was delivered. Thank you for shopping with us!");
    }

    void notDelivered(Order o, Undelivered reason) {
        var why = switch (reason) {
            case REFUSED -> " was not delivered: the courier says it was refused at the door.";
            case AWAY -> " was not delivered: the courier says nobody was there to take it.";
            case ADDRESS -> " was not delivered: the courier could not find the address.";
            case OTHER -> " could not be delivered.";
        };
        send(o, "order " + o.shown() + why + " It comes back to us, and there is nothing to pay.");
    }

    void cancelled(Order o, By by, String reason) {
        if (by == By.SHOPPER) {
            send(o, "order " + o.shown() + " is cancelled, as you asked. There is nothing to pay.");
            return;
        }
        var why = sentence(reason);
        send(o, "we are sorry, we had to cancel order " + o.shown() + ". " + (why.isEmpty() ? "" : why + " ")
                + "There is nothing to pay.");
    }

    void returnAsked(Order o, Return r) {
        send(o, "we have your return of order " + o.shown() + ": " + things(r) + ". We text you when a courier comes "
                + "to collect it. When it is back with us and checked, we send " + Rupees.of(r.back()) + " to your "
                + r.sentTo() + ".");
    }

    void returnWithdrawn(Order o) {
        send(o, "your return of order " + o.shown() + " is stopped, as you asked. You keep the things.");
    }

    void pickup(Order o, Return r) {
        var p = Objects.requireNonNull(r.pickup());
        var follow = p.link() == null ? "" : " Follow it here: " + p.link();
        send(o, p.courier() + " comes to collect your return of order " + o.shown() + ", parcel number " + p.tracking()
                + ". Please have the things ready in their box." + follow);
    }

    void returnReceived(Order o, Return r) {
        send(o, "your return of order " + o.shown() + " is back with us and fine. We send " + Rupees.of(r.back())
                + " to your " + r.sentTo() + " soon, and text you when it is sent.");
    }

    void returnRefused(Order o, String reason) {
        send(o, "we are sorry, we cannot take back the things of order " + o.shown() + ". " + sentence(reason));
    }

    void refunded(Order o, Return r) {
        var sent = Objects.requireNonNull(r.refund());
        send(o, "we sent " + Rupees.of(r.back()) + " to your " + r.sentTo() + " for your return of order " + o.shown()
                + ". The bank's reference is " + sent.reference() + ".");
    }

    private static String things(Return r) {
        int n = r.things();
        return n == 1 ? "1 thing" : n + " things";
    }

    /** Words a person wrote, ending as a sentence ends. */
    private static String sentence(String words) {
        var s = words.strip();
        return s.isEmpty() || s.matches("(?s).*[.!?]$") ? s : s + ".";
    }

    private void send(Order o, String words) {
        outbox.tell(o.phone(), PURPOSE, "Your order " + o.shown(), settings.shopName() + ": " + words, null);
    }
}

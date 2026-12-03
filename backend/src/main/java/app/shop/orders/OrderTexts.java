package app.shop.orders;

import java.time.format.DateTimeFormatter;
import java.util.Locale;

import app.shop.messages.Outbox;
import app.shop.orders.Orders.By;
import app.shop.orders.Orders.Order;
import app.shop.orders.Orders.Shipment;
import app.shop.platform.Rupees;
import app.shop.settings.Settings;

import org.springframework.stereotype.Component;

/** The texts a shopper gets as an order goes on: placed, on its way, out for delivery, delivered or cancelled. */
@Component
class OrderTexts {

    private static final String PURPOSE = "order";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH);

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

    void cancelled(Order o, By by, String reason) {
        if (by == By.SHOPPER) {
            send(o, "order " + o.shown() + " is cancelled, as you asked. There is nothing to pay.");
            return;
        }
        var why = reason.strip();
        if (!why.isEmpty() && !why.matches(".*[.!?]$")) {
            why += ".";
        }
        send(o, "we are sorry, we had to cancel order " + o.shown() + ". " + (why.isEmpty() ? "" : why + " ")
                + "There is nothing to pay.");
    }

    private void send(Order o, String words) {
        outbox.text(o.phone(), PURPOSE, settings.shopName() + ": " + words);
    }
}

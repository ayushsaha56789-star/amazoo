package app.shop.orders;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;

import app.shop.messages.Outbox;
import app.shop.messages.SmsText;
import app.shop.orders.Orders.By;
import app.shop.orders.Orders.Order;
import app.shop.orders.Orders.Shipment;
import app.shop.orders.Orders.Undelivered;
import app.shop.orders.Returns.RefundTo;
import app.shop.orders.Returns.Return;
import app.shop.platform.Rupees;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The texts a shopper gets as an order goes on: placed, on its way, out for delivery, delivered, not delivered or
 * cancelled; and as a return goes on. Those of an order paid online say that nothing is to be paid at the door, and
 * that the money goes back when it is cancelled, not delivered or sent back; money it could not take goes back with a text too. Their words are those of the list of texts ({@link SmsText}), as they are
 * registered. Each goes by email too when the account has an email address, and the email may say more than a text
 * can: the link to follow a parcel, or why the shop cancelled. Where the money of a return goes is only ever said
 * masked. What the staff wrote about a parcel that was not delivered is never sent: only why, as the courier says.
 */
@Component
class OrderTexts {

    static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH);

    private final Outbox outbox;

    OrderTexts(Outbox outbox) {
        this.outbox = outbox;
    }

    void placed(Order o) {
        if (o.paid()) {
            send(o, SmsText.ORDER_PAID.with("order", o.shown(), "amount", Rupees.of(o.total()),
                    "day", DAY.format(o.arrivesOn())), null);
            return;
        }
        send(o, SmsText.ORDER_PLACED.with("order", o.shown(), "day", DAY.format(o.arrivesOn()),
                "amount", Rupees.of(o.total())), null);
    }

    void shipped(Order o, Shipment s) {
        if (o.paid()) {
            send(o, SmsText.ORDER_SHIPPED_PAID.with("order", o.shown(), "courier", s.courier(), "parcel", s.tracking()),
                    follow(s.link()));
            return;
        }
        send(o, SmsText.ORDER_SHIPPED.with("order", o.shown(), "courier", s.courier(), "parcel", s.tracking(),
                "amount", Rupees.of(o.total())), follow(s.link()));
    }

    void out(Order o) {
        if (o.paid()) {
            send(o, SmsText.ORDER_OUT_PAID.with("order", o.shown()), null);
            return;
        }
        send(o, SmsText.ORDER_OUT.with("order", o.shown(), "amount", Rupees.of(o.total())), null);
    }

    void delivered(Order o) {
        send(o, SmsText.ORDER_DELIVERED.with("order", o.shown()), null);
    }

    void notDelivered(Order o, Undelivered reason) {
        if (o.paid()) {
            send(o, SmsText.NOT_DELIVERED_PAID.with("order", o.shown(), "amount", Rupees.of(o.total())), null);
            return;
        }
        var text = switch (reason) {
            case REFUSED -> SmsText.NOT_DELIVERED_REFUSED;
            case AWAY -> SmsText.NOT_DELIVERED_AWAY;
            case ADDRESS -> SmsText.NOT_DELIVERED_ADDRESS;
            case OTHER -> SmsText.NOT_DELIVERED;
        };
        send(o, text.with("order", o.shown()), null);
    }

    void cancelled(Order o, By by, String reason) {
        if (o.paid()) {
            var amount = Rupees.of(o.total());
            if (by == By.SHOPPER) {
                send(o, SmsText.CANCELLED_AS_ASKED_PAID.with("order", o.shown(), "amount", amount), null);
            } else {
                send(o, SmsText.CANCELLED_BY_US_PAID.with("order", o.shown(), "amount", amount), why(reason));
            }
            return;
        }
        if (by == By.SHOPPER) {
            send(o, SmsText.CANCELLED_AS_ASKED.with("order", o.shown()), null);
            return;
        }
        send(o, SmsText.CANCELLED_BY_US.with("order", o.shown()), why(reason));
    }

    /** Money paid online that the order could not take, such as money that came too late or twice, goes back. */
    void moneyBack(Order o, BigDecimal amount) {
        send(o, SmsText.MONEY_BACK.with("amount", Rupees.of(amount), "order", o.shown()), null);
    }

    void returnAsked(Order o, Return r) {
        var amount = Rupees.of(r.back());
        send(o, r.refundTo() == RefundTo.SOURCE
                ? SmsText.RETURN_ASKED_ONLINE.with("order", o.shown(), "things", things(r), "amount", amount)
                : SmsText.RETURN_ASKED.with("order", o.shown(), "things", things(r), "amount", amount,
                        "account", r.sentTo()), null);
    }

    void returnWithdrawn(Order o) {
        send(o, SmsText.RETURN_STOPPED.with("order", o.shown()), null);
    }

    void pickup(Order o, Return r) {
        var p = Objects.requireNonNull(r.pickup());
        send(o, SmsText.RETURN_PICKUP.with("courier", p.courier(), "order", o.shown(), "parcel", p.tracking()),
                follow(p.link()));
    }

    void returnReceived(Order o, Return r) {
        var amount = Rupees.of(r.back());
        send(o, r.refundTo() == RefundTo.SOURCE
                ? SmsText.RETURN_BACK_ONLINE.with("order", o.shown(), "amount", amount)
                : SmsText.RETURN_BACK.with("order", o.shown(), "amount", amount, "account", r.sentTo()), null);
    }

    void returnRefused(Order o, String reason) {
        send(o, SmsText.RETURN_REFUSED.with("order", o.shown()), why(reason));
    }

    void refunded(Order o, Return r) {
        var sent = Objects.requireNonNull(r.refund());
        var amount = Rupees.of(r.back());
        send(o, r.refundTo() == RefundTo.SOURCE
                ? SmsText.REFUND_SENT_ONLINE.with("amount", amount, "order", o.shown())
                : SmsText.REFUND_SENT.with("amount", amount, "account", r.sentTo(), "order", o.shown(),
                        "reference", sent.reference()), null);
    }

    private static String things(Return r) {
        int n = r.things();
        return n == 1 ? "1 thing" : n + " things";
    }

    private static @Nullable String follow(@Nullable String link) {
        return link == null ? null : "Follow it here: " + link;
    }

    /** Why, in the words a person of the shop wrote, ending as a sentence ends. */
    private static @Nullable String why(String words) {
        var s = words.strip();
        return s.isEmpty() ? null : "The reason: " + (s.matches("(?s).*[.!?]$") ? s : s + ".");
    }

    private void send(Order o, SmsText.Filled text, @Nullable String more) {
        outbox.tell(o.phone(), "Your order " + o.shown(), text, more);
    }
}

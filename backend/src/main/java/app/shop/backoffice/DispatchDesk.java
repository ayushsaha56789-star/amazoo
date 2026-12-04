package app.shop.backoffice;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

import app.shop.backoffice.DispatchController.BackText;
import app.shop.backoffice.DispatchController.DispatchLine;
import app.shop.backoffice.DispatchController.DispatchList;
import app.shop.backoffice.DispatchController.DispatchOrder;
import app.shop.backoffice.DispatchController.DispatchRow;
import app.shop.backoffice.DispatchController.DispatchStep;
import app.shop.backoffice.DispatchController.HandOver;
import app.shop.backoffice.DispatchController.Handed;
import app.shop.backoffice.DispatchController.NotDeliveredText;
import app.shop.backoffice.DispatchController.OtherParcels;
import app.shop.backoffice.DispatchController.ParcelBack;
import app.shop.backoffice.DispatchController.ShipTo;
import app.shop.backoffice.DispatchController.StepCount;
import app.shop.orders.Invoices;
import app.shop.orders.Orders;
import app.shop.orders.Orders.Moved;
import app.shop.orders.Orders.Order;
import app.shop.orders.Orders.Refusals;
import app.shop.orders.Orders.Status;
import app.shop.orders.Orders.Undelivered;
import app.shop.papers.Papers;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.staff.ActivityLog;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The steps of an order after it was confirmed, and of a parcel that was not delivered. A step that moved the order is
 * written to the activity log. The orders of a mobile number whose parcels came back before are marked, so that who
 * packs sees it: the owner decides what is done about them.
 */
@Service
class DispatchDesk {

    static final int PAGE = 50;
    private static final String MISSING = "There is no order with this number.";

    /** A paper to print: the name of its file, and the PDF. */
    record Paper(String name, byte[] pdf) {}

    private final Orders orders;
    private final Invoices invoices;
    private final Papers papers;
    private final ActivityLog log;

    DispatchDesk(Orders orders, Invoices invoices, Papers papers, ActivityLog log) {
        this.orders = orders;
        this.invoices = invoices;
        this.papers = papers;
        this.log = log;
    }

    DispatchList list(@Nullable String step, String words, int page) {
        var status = step == null || step.isBlank() ? null : status(step);
        int at = Math.max(1, page);
        var found = orders.listed(status, tidy(words), (at - 1) * PAGE, PAGE);
        int pages = Math.max(1, (found.total() + PAGE - 1) / PAGE);
        var refusals = orders.refusals(found.orders().stream().map(Order::id).toList());
        var rows = found.orders().stream().map(o -> row(o, refusals.getOrDefault(o.id(), Refusals.NONE))).toList();
        var counts = orders.counts().entrySet().stream().map(e -> new StepCount(e.getKey(), e.getValue())).toList();
        return new DispatchList(rows, found.total(), at, pages, counts);
    }

    DispatchOrder order(String number) {
        return view(find(number));
    }

    /** The invoice of an order, made when it was packed: printed, it goes in the box. */
    Paper invoice(String number) {
        var bill = invoices.bill(find(number))
                .orElseThrow(() -> new NotFound("This order has no invoice yet. It gets one when it is packed."));
        return new Paper("invoice-" + bill.invoice().fileName() + ".pdf", papers.invoice(bill));
    }

    /** The label of the parcel of a packed order, until it is delivered; none for one cancelled or not delivered. */
    Paper label(String number) {
        var order = find(number);
        if (order.status() == Status.CANCELLED) {
            throw new Refused("step", "This order was cancelled, so its parcel is not sent.");
        }
        if (order.status().undelivered()) {
            throw new Refused("step", "This parcel was not delivered: it comes back to the shop.");
        }
        if (order.status() == Status.DELIVERED) {
            throw new Refused("step", "This order was delivered already.");
        }
        var invoice = invoices.of(order.id()).orElseThrow(() -> new Refused("step",
                "Please mark it as packed first: that makes its invoice and its label."));
        return new Paper("label-" + order.shown() + ".pdf", papers.label(order, invoice));
    }

    @Transactional
    DispatchOrder packed(String number) {
        return done(orders.pack(find(number).number()), "Packed order %s.");
    }

    @Transactional
    DispatchOrder shipped(String number, HandOver parcel) {
        var link = parcel.link() == null || parcel.link().isBlank() ? null : parcel.link().strip();
        var moved = orders.ship(find(number).number(), tidy(parcel.courier()), parcel.tracking().strip(), link);
        if (moved.moved()) {
            var s = moved.order().shipment();
            log.write("order", moved.order().id(), "Handed order " + moved.order().shown() + " to "
                    + (s == null ? "the courier" : s.courier() + ", parcel number " + s.tracking()) + ".");
        }
        return view(moved.order());
    }

    @Transactional
    DispatchOrder out(String number) {
        return done(orders.out(find(number).number()), "Sent order %s out for delivery.");
    }

    @Transactional
    DispatchOrder delivered(String number) {
        return done(orders.deliver(find(number).number()), "Delivered order %s.");
    }

    @Transactional
    DispatchOrder cancel(String number, String reason) {
        var why = tidy(reason);
        if (why.isEmpty()) {
            throw new Refused("reason", "Please write why, for the shopper.");
        }
        var moved = orders.cancel(find(number).number(), Orders.By.SHOP, why);
        if (moved.moved()) {
            log.write("order", moved.order().id(),
                    "Cancelled order " + moved.order().shown() + ": " + Phrases.brief(why));
        }
        return view(moved.order());
    }

    /** Not delivered, as the courier says: the parcel comes back, and the shopper gets a text. */
    @Transactional
    DispatchOrder notDelivered(String number, NotDeliveredText text, long staff) {
        var words = text.words() == null ? "" : tidy(text.words());
        if (text.reason() == Undelivered.OTHER && words.isEmpty()) {
            throw new Refused("words", "Please write why it was not delivered.");
        }
        var moved = orders.notDelivered(find(number).number(), text.reason(), words, staff);
        if (moved.moved()) {
            var why = switch (text.reason()) {
                case REFUSED -> "refused at the door.";
                case AWAY -> "nobody was there to take it.";
                case ADDRESS -> "the courier could not find the address.";
                case OTHER -> Phrases.brief(words);
            };
            log.write("order", moved.order().id(), "Order " + moved.order().shown() + " is coming back: " + why);
        }
        return view(moved.order());
    }

    /** The parcel that came back is checked: what is fine is on the shelf again, and what is not is written down. */
    @Transactional
    DispatchOrder back(String number, BackText text, long staff) {
        var damage = text.damage() == null ? "" : tidy(text.damage());
        var moved = orders.back(find(number).number(), text.fine(), damage, staff);
        if (moved.moved()) {
            var order = moved.order();
            int all = order.lines().stream().mapToInt(Orders.Line::quantity).sum();
            int fine = text.fine().stream().mapToInt(Integer::intValue).sum();
            log.write("order", order.id(), "Order " + order.shown() + " is back in the shop: " + fine + " of " + all
                    + (all == 1 ? " thing" : " things") + " back on the shelf."
                    + (damage.isEmpty() ? "" : " Not fine: " + Phrases.brief(damage)));
        }
        return view(moved.order());
    }

    private DispatchOrder done(Moved moved, String sentence) {
        if (moved.moved()) {
            log.write("order", moved.order().id(), sentence.formatted(moved.order().shown()));
        }
        return view(moved.order());
    }

    /** Only confirmed orders: one that waits for its code, or lapsed, is not the work of the shop. */
    private Order find(String typed) {
        return Orders.number(typed).flatMap(orders::withNumber).filter(o -> o.status().confirmed())
                .orElseThrow(() -> new NotFound(MISSING));
    }

    private static Status status(String step) {
        try {
            var s = Status.valueOf(step.strip().toUpperCase(Locale.ROOT));
            if (s.confirmed()) {
                return s;
            }
        } catch (IllegalArgumentException e) {
            // said below
        }
        throw new Refused("step", "There is no such step.");
    }

    private static DispatchRow row(Order o, Refusals before) {
        int things = o.lines().stream().mapToInt(Orders.Line::quantity).sum();
        var confirmed = o.confirmedAt() == null ? o.placedAt() : o.confirmedAt();
        return new DispatchRow(o.shown(), o.status(), confirmed, o.address().name(), o.address().city(),
                o.address().pin(), o.phone(), things, Phrases.rupees(o.total()), o.arrivesOn(), before.refused());
    }

    private DispatchOrder view(Order o) {
        var a = o.address();
        var lines = o.lines().stream().map(l -> new DispatchLine(l.sku(), l.name(), l.colour(), l.size(), l.quantity(),
                Phrases.rupees(l.price()), Phrases.rupees(l.price().multiply(BigDecimal.valueOf(l.quantity()))))).toList();
        var steps = o.steps().stream().map(s -> new DispatchStep(s.status(), s.at())).toList();
        var s = o.shipment();
        var c = o.cancelled();
        var b = o.cameBack();
        var others = orders.refusals(List.of(o.id())).getOrDefault(o.id(), Refusals.NONE);
        return new DispatchOrder(o.shown(), o.status(), o.phone(),
                new ShipTo(a.name(), a.house(), a.area(), a.city(), a.state(), a.pin()), lines, Phrases.rupees(o.items()),
                Phrases.rupees(o.delivery()), Phrases.rupees(o.total()), o.arrivesOn(), steps,
                s == null ? null : new Handed(s.courier(), s.tracking(), s.link(), s.handedAt()),
                c == null ? null : c.by() == Orders.By.SHOP ? "The shop" : "The shopper",
                c == null || c.reason().isEmpty() ? null : c.reason(),
                invoices.of(o.id()).map(Invoices.Invoice::number).orElse(null),
                b == null ? null : new ParcelBack(b.reason(), b.words(), b.saidAt(), b.checkedAt(), b.fine(), b.damage()),
                others.back() == 0 ? null : new OtherParcels(others.back(), others.refused()));
    }

    private static String tidy(String text) {
        return text.strip().replaceAll("\\s+", " ");
    }
}

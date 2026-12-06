package app.shop.backoffice;

import java.math.BigDecimal;
import java.util.Locale;

import app.shop.backoffice.DispatchController.DispatchLine;
import app.shop.backoffice.DispatchController.HandOver;
import app.shop.backoffice.DispatchController.Handed;
import app.shop.backoffice.DispatchController.ShipTo;
import app.shop.backoffice.DispatchDesk.Paper;
import app.shop.backoffice.ReturnsController.PayeeDetails;
import app.shop.backoffice.ReturnsController.ReturnCase;
import app.shop.backoffice.ReturnsController.ReturnCount;
import app.shop.backoffice.ReturnsController.ReturnList;
import app.shop.backoffice.ReturnsController.ReturnRow;
import app.shop.orders.CreditNotes;
import app.shop.orders.Orders;
import app.shop.orders.Returns;
import app.shop.orders.Returns.Return;
import app.shop.orders.Returns.Went;
import app.shop.papers.Papers;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.staff.ActivityLog;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The steps of a return. A step that moved it is written to the activity log of its order, and so is a look at where its
 * money goes. Once its money is sent, a return has its credit note, to print.
 */
@Service
class ReturnsDesk {

    static final int PAGE = 50;
    private static final String MISSING = "There is no return of this order.";

    private final Returns returns;
    private final Orders orders;
    private final CreditNotes creditNotes;
    private final Papers papers;
    private final ActivityLog log;

    ReturnsDesk(Returns returns, Orders orders, CreditNotes creditNotes, Papers papers, ActivityLog log) {
        this.returns = returns;
        this.orders = orders;
        this.creditNotes = creditNotes;
        this.papers = papers;
        this.log = log;
    }

    ReturnList list(@Nullable String step, String words, int page) {
        var state = step == null || step.isBlank() ? null : state(step);
        int at = Math.max(1, page);
        var found = returns.listed(state, tidy(words), (at - 1) * PAGE, PAGE);
        int pages = Math.max(1, (found.total() + PAGE - 1) / PAGE);
        var rows = found.returns().stream().map(r -> new ReturnRow(r.shown(), r.state(), r.askedAt(), r.from().name(),
                r.from().city(), r.phone(), r.things(), Phrases.rupees(r.back()))).toList();
        var counts = returns.counts().entrySet().stream().map(e -> new ReturnCount(e.getKey(), e.getValue())).toList();
        return new ReturnList(rows, found.total(), at, pages, counts);
    }

    ReturnCase one(String number) {
        var r = returns.ofNumber(number(number)).orElseThrow(() -> new NotFound(MISSING));
        return view(r, orders.withNumber(r.number()).orElseThrow());
    }

    /** The credit note of a return, made when its money was sent: it lowers the invoice of its order. */
    Paper creditNote(String number) {
        var r = returns.ofNumber(number(number)).orElseThrow(() -> new NotFound(MISSING));
        var note = creditNotes.note(r, orders.withNumber(r.number()).orElseThrow()).orElseThrow(
                () -> new NotFound("This return has no credit note yet. It gets one when its money is sent."));
        return new Paper("credit-note-" + note.note().fileName() + ".pdf", papers.creditNote(note));
    }

    @Transactional
    ReturnCase pickup(String number, HandOver parcel) {
        var link = parcel.link() == null || parcel.link().isBlank() ? null : parcel.link().strip();
        var went = returns.pickup(number(number), tidy(parcel.courier()), parcel.tracking().strip(), link);
        var p = went.back().pickup();
        if (went.moved() && p != null) {
            write(went, "Asked " + p.courier() + " to collect the return of order " + went.order().shown()
                    + ", parcel number " + p.tracking() + ".");
        }
        return view(went);
    }

    @Transactional
    ReturnCase received(String number, boolean deliveryBack) {
        var went = returns.receive(number(number), deliveryBack);
        if (went.moved()) {
            int things = went.back().things();
            write(went, "Took back the return of order " + went.order().shown() + ": " + things
                    + (things == 1 ? " thing is" : " things are") + " back on the shelf."
                    + (went.back().delivery().signum() > 0 ? " The delivery charge goes back too." : "")
                    + (went.back().refundTo() == Returns.RefundTo.SOURCE
                            ? " Its money goes back online by itself, to how the order was paid." : ""));
        }
        return view(went);
    }

    @Transactional
    ReturnCase refuse(String number, String reason) {
        var why = tidy(reason);
        if (why.isEmpty()) {
            throw new Refused("reason", "Please write why, for the shopper.");
        }
        var went = returns.refuse(number(number), why);
        if (went.moved()) {
            write(went, "Refused the return of order " + went.order().shown() + ": " + Phrases.brief(why));
        }
        return view(went);
    }

    @Transactional
    PayeeDetails details(String number) {
        long n = number(number);
        var payee = returns.payee(n);
        var r = returns.ofNumber(n).orElseThrow(() -> new NotFound(MISSING));
        log.write("order", r.orderId(), "Looked at where the money of the return of order " + r.shown() + " goes: the "
                + payee.masked() + ".");
        return new PayeeDetails(payee.to(), payee.upi(), payee.account(), payee.ifsc(), payee.holder(), payee.masked(),
                Phrases.rupees(r.back()));
    }

    @Transactional
    ReturnCase refunded(String number, String reference, long staff) {
        var went = returns.refund(number(number), reference.replaceAll("\\s+", "").toUpperCase(Locale.ROOT), staff);
        var sent = went.back().refund();
        if (went.moved() && sent != null) {
            write(went, "Sent " + Phrases.rupees(went.back().back()) + " to the " + went.back().sentTo()
                    + " for the return of order " + went.order().shown() + ", with the reference " + sent.reference()
                    + ".");
        }
        return view(went);
    }

    private void write(Went went, String sentence) {
        log.write("order", went.order().id(), sentence);
    }

    private static long number(String typed) {
        return Orders.number(typed).orElseThrow(() -> new NotFound(MISSING));
    }

    private static Returns.State state(String step) {
        try {
            return Returns.State.valueOf(step.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Refused("step", "There is no such step.");
        }
    }

    private ReturnCase view(Went went) {
        return view(went.back(), went.order());
    }

    private ReturnCase view(Return r, Orders.Order o) {
        var a = r.from();
        var things = r.items().stream().map(i -> {
            var l = o.lines().get(i.position());
            return new DispatchLine(l.sku(), l.name(), l.colour(), l.size(), i.quantity(), Phrases.rupees(l.price()),
                    Phrases.rupees(l.price().multiply(BigDecimal.valueOf(i.quantity()))));
        }).toList();
        var p = r.pickup();
        var f = r.refund();
        return new ReturnCase(r.shown(), r.state(), r.phone(),
                new ShipTo(a.name(), a.house(), a.area(), a.city(), a.state(), a.pin()), things, r.reason(), r.words(),
                Phrases.rupees(r.amount()), Phrases.rupees(r.delivery()), Phrases.rupees(r.back()),
                o.delivery().signum() > 0 ? Phrases.rupees(o.delivery()) : null, r.refundTo(), r.sentTo(),
                p == null ? null : new Handed(p.courier(), p.tracking(), p.link(), p.at()),
                r.refusedBecause().isEmpty() ? null : r.refusedBecause(), f == null ? null : f.reference(),
                f == null ? null : f.by(), f == null ? null : f.at(), r.askedAt(), r.receivedAt(), r.closedAt(),
                creditNotes.of(r.id()).map(CreditNotes.CreditNote::number).orElse(null));
    }

    private static String tidy(String text) {
        return text.strip().replaceAll("\\s+", " ");
    }
}

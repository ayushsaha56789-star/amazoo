package app.shop.storefront;

import java.time.Instant;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import app.shop.complaints.Complaints;
import app.shop.complaints.Complaints.Complaint;
import app.shop.customer.Sessions.Session;
import app.shop.orders.Orders;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Complaints, made without writing to anyone: what it is about, the order if it is about one, and what happened. A text
 * confirms it at once with its number, and the deadlines of the shop are shown with it: a first answer within 48 hours,
 * and a resolution within a month. The complaints are kept with the account, so a guest signs in first.
 */
@RestController
@RequestMapping("/api/shop/complaints")
class ComplaintController {

    /** The complaints of the account, newest first. A guest has none. */
    record MyComplaints(List<ComplaintRow> rows) {}

    /** One complaint of the list, with the start of what the shopper wrote. */
    record ComplaintRow(String number, Complaints.About about, @Nullable String order, Complaints.Progress state,
            Instant madeAt, String first) {}

    /** A new complaint: what it is about, the order it is about (123-456-789) or none, and what happened. */
    record ComplaintAsk(@Nullable String about, @Nullable String order, @Nullable String words) {}

    /** What the shopper adds to an open complaint. */
    record ComplaintReply(@Nullable String words) {}

    /** What was written: by the shopper, or by the shop. */
    record ComplaintSaid(boolean fromShop, String body, Instant at) {}

    /** One complaint, with everything written. "answerBy" and "resolveBy" are the deadlines of the shop. */
    record ComplaintPage(String number, Complaints.About about, @Nullable String order, Complaints.Progress state,
            Instant madeAt, Instant answerBy, Instant resolveBy, @Nullable Instant answeredAt,
            @Nullable Instant closedAt, List<ComplaintSaid> messages) {}

    private static final String MISSING = "There is no complaint with this number.";

    private final Complaints complaints;
    private final Shoppers shoppers;

    ComplaintController(Complaints complaints, Shoppers shoppers) {
        this.complaints = complaints;
        this.shoppers = shoppers;
    }

    @GetMapping
    MyComplaints mine(HttpServletRequest request) {
        var rows = shoppers.session(request).map(s -> complaints.ofCustomer(s.customer())).orElse(List.of()).stream()
                .map(c -> new ComplaintRow(c.shown(), c.about(), order(c), c.state(), c.madeAt(), c.first()))
                .toList();
        return new MyComplaints(rows);
    }

    @PostMapping
    ComplaintPage make(@RequestBody ComplaintAsk ask, HttpServletRequest request) {
        var session = signedIn(request);
        var about = Complaints.about(ask.about());
        var typed = ask.order();
        Long order = null;
        if (typed != null && !typed.isBlank()) {
            order = Orders.number(typed)
                    .orElseThrow(() -> new Refused("order", "Please choose one of your orders, or none."));
        }
        return page(complaints.make(session.customer(), about, order, ask.words()));
    }

    /** A complaint of the account: C-123456, or its six digits. */
    @GetMapping("/{number}")
    ComplaintPage complaint(@PathVariable String number, HttpServletRequest request) {
        var session = signedIn(request);
        return page(complaints.mine(session.customer(), number(number)).orElseThrow(() -> new NotFound(MISSING)));
    }

    @PostMapping("/{number}/messages")
    ComplaintPage write(@PathVariable String number, @RequestBody ComplaintReply reply, HttpServletRequest request) {
        var session = signedIn(request);
        return page(complaints.write(session.customer(), number(number), reply.words()));
    }

    private Session signedIn(HttpServletRequest request) {
        return shoppers.session(request)
                .orElseThrow(() -> new Refused("phone", "Please sign in first: your complaints are kept with your"
                        + " mobile number."));
    }

    private static int number(String typed) {
        return Complaints.number(typed).orElseThrow(() -> new NotFound(MISSING));
    }

    private static @Nullable String order(Complaint c) {
        var number = c.order();
        return number == null ? null : Orders.shown(number);
    }

    /** The shop speaks as one: who of the staff wrote an answer stays in the admin. */
    private static ComplaintPage page(Complaint c) {
        var messages = c.messages().stream().map(m -> new ComplaintSaid(m.fromShop(), m.body(), m.at())).toList();
        return new ComplaintPage(c.shown(), c.about(), order(c), c.state(), c.madeAt(), c.answerBy(), c.resolveBy(),
                c.answeredAt(), c.closedAt(), messages);
    }
}

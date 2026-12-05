package app.shop.storefront;

import java.time.Duration;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import app.shop.customer.Codes;
import app.shop.customer.Phone;
import app.shop.orders.Orders;
import app.shop.papers.Papers;
import app.shop.payments.Payments;
import app.shop.platform.Refused;
import app.shop.storefront.Checkout.CheckoutPage;
import app.shop.storefront.Checkout.OrderPage;
import app.shop.storefront.Checkout.PlaceOrder;
import app.shop.storefront.Checkout.Placed;
import app.shop.storefront.Checkout.ReturnAsk;
import app.shop.storefront.Checkout.Who;

import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * The checkout and the orders of the browser that asks. An order is placed with one button, and a guest confirms it
 * with the code texted to their phone. An order paid online is confirmed by its money, once its code was typed.
 */
@RestController
@RequestMapping("/api/shop")
class OrderController {

    /** The code from the text, as typed. */
    record OrderCode(@Nullable String code) {}

    private final Checkout checkout;
    private final Shoppers shoppers;
    private final Codes codes;
    private final Papers papers;

    OrderController(Checkout checkout, Shoppers shoppers, Codes codes, Papers papers) {
        this.checkout = checkout;
        this.shoppers = shoppers;
        this.codes = codes;
        this.papers = papers;
    }

    /** "pin" is checked first: a PIN code we do not deliver to is said at once, before the rest is typed. */
    @GetMapping("/checkout")
    CheckoutPage checkout(HttpServletRequest request, @RequestParam(required = false) @Nullable String pin) {
        return checkout.page(who(request), pin);
    }

    @PostMapping("/orders")
    Placed place(@RequestBody PlaceOrder form, HttpServletRequest request, HttpServletResponse response) {
        var session = shoppers.session(request).orElse(null);
        return checkout.place(shoppers.owner(request, response), session, form, request.getRemoteAddr());
    }

    /**
     * Another code for an order that waits for one. The request is JSON ({}), like every other change, so that no
     * other website can send texts in somebody's name.
     */
    @PostMapping(path = "/orders/{number}/code", consumes = MediaType.APPLICATION_JSON_VALUE)
    Placed code(@PathVariable String number, HttpServletRequest request) {
        return checkout.code(who(request), number, request.getRemoteAddr());
    }

    /**
     * The code from the text confirms the order; of an order paid online, it says that the number is the shopper's
     * own, and the order can be paid. A wrong code counts as a try even though the answer is no; a second press after
     * a right one finds the order confirmed, or checked.
     */
    @PostMapping("/orders/{number}/confirm")
    Placed confirm(@PathVariable String number, @RequestBody OrderCode typed, HttpServletRequest request) {
        var who = who(request);
        var order = checkout.mine(who, number);
        if (!typed(order)) {
            if (!order.open()) {
                throw new Refused("code", Orders.LATE);
            }
            try {
                codes.useForOrder(new Phone(order.phone()), typed.code());
            } catch (Refused wrong) {
                var now = checkout.mine(who, number);
                if (!typed(now)) {
                    throw wrong;
                }
                return checkout.placed(now, Duration.ZERO);
            }
            order = order.pay() == Orders.Pay.ONLINE ? checkout.checked(order) : checkout.confirm(order, who.owner());
        }
        return checkout.placed(order, Duration.ZERO);
    }

    /**
     * Where the shopper pays their order online, once its code was typed: the page of the payment gateway, which
     * sends them back to the page of the order. JSON ({}), as with cancelling. Asked again while a payment is open,
     * the same page comes back.
     */
    @PostMapping(path = "/orders/{number}/pay", consumes = MediaType.APPLICATION_JSON_VALUE)
    Payments.Started pay(@PathVariable String number, HttpServletRequest request) {
        return checkout.pay(who(request), number, ServletUriComponentsBuilder.fromCurrentContextPath().build().toUri());
    }

    /** How paying the shopper's order online stands, such as when the gateway sent them back. */
    @GetMapping("/orders/{number}/paying")
    Payments.Paying paying(@PathVariable String number, HttpServletRequest request) {
        return checkout.paying(who(request), number);
    }

    /**
     * The orders of the browser that asks, newest first: those of its account, from every browser, or else those its
     * guest placed. Only confirmed ones, at most 50.
     */
    @GetMapping("/orders")
    List<OrderPage> orders(HttpServletRequest request) {
        return checkout.orders(who(request));
    }

    @GetMapping("/orders/{number}")
    OrderPage order(@PathVariable String number, HttpServletRequest request) {
        return checkout.page(checkout.mine(who(request), number));
    }

    /** The invoice of the shopper's order as a PDF, once the order was packed. */
    @GetMapping(path = "/orders/{number}/invoice", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> invoice(@PathVariable String number, HttpServletRequest request) {
        var bill = checkout.bill(who(request), number);
        return Papers.download("invoice-" + bill.invoice().fileName() + ".pdf", papers.invoice(bill));
    }

    /** The credit note of the return of the shopper's order as a PDF, once its money was sent. */
    @GetMapping(path = "/orders/{number}/credit-note", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> creditNote(@PathVariable String number, HttpServletRequest request) {
        var note = checkout.creditNote(who(request), number);
        return Papers.download("credit-note-" + note.note().fileName() + ".pdf", papers.creditNote(note));
    }

    /**
     * The shopper cancels their order while it is still in the shop. The request is JSON ({}), so that no other website
     * can cancel it; pressed twice, the order stays cancelled.
     */
    @PostMapping(path = "/orders/{number}/cancel", consumes = MediaType.APPLICATION_JSON_VALUE)
    OrderPage cancel(@PathVariable String number, HttpServletRequest request) {
        return checkout.cancel(who(request), number);
    }

    /**
     * The shopper sends things of a delivered order back, within 7 days: what, why if they like, and where the money
     * goes. Sent twice, it is one return.
     */
    @PostMapping(path = "/orders/{number}/return", consumes = MediaType.APPLICATION_JSON_VALUE)
    OrderPage giveBack(@PathVariable String number, @RequestBody ReturnAsk ask, HttpServletRequest request) {
        return checkout.giveBack(who(request), number, ask);
    }

    /** The shopper stops their return, while no courier was asked to collect it. JSON ({}), as with cancelling. */
    @PostMapping(path = "/orders/{number}/return/withdraw", consumes = MediaType.APPLICATION_JSON_VALUE)
    OrderPage withdraw(@PathVariable String number, HttpServletRequest request) {
        return checkout.keep(who(request), number);
    }

    /** Whether the code of an order was typed: a cash order is confirmed then, and one paid online checked. */
    private static boolean typed(Orders.Order order) {
        return order.pay() == Orders.Pay.ONLINE ? order.checked() : order.status().confirmed();
    }

    private Who who(HttpServletRequest request) {
        var session = shoppers.session(request);
        return new Who(shoppers.known(request).orElse(null), session.orElse(null));
    }
}

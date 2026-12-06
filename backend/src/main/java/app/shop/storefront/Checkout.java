package app.shop.storefront;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import app.shop.cart.Carts;
import app.shop.coupon.Coupons;
import app.shop.customer.Codes;
import app.shop.customer.Customers;
import app.shop.customer.Networks;
import app.shop.customer.Phone;
import app.shop.customer.Sessions.Session;
import app.shop.delivery.Area;
import app.shop.delivery.Delivery;
import app.shop.delivery.States;
import app.shop.orders.CreditNotes;
import app.shop.orders.Invoices;
import app.shop.orders.Orders;
import app.shop.orders.Returns;
import app.shop.payments.Payments;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.platform.Rupees;
import app.shop.settings.Settings;
import app.shop.stock.Holds;
import app.shop.storefront.Views.Arrival;
import app.shop.storefront.Views.CartPage;
import app.shop.storefront.Views.Money;
import app.shop.storefront.Views.Picture;
import app.shop.storefront.Views.Stand;

import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The checkout: one page with the address, the day it arrives, how it is paid and one button. "Place order" holds
 * the things for 15 minutes; a guest confirms the order with the code texted to their phone, and a signed-in shopper,
 * whose number was confirmed when they signed in, does not need one. An order paid online is confirmed by its money
 * instead, paid on the gateway's page once the code was typed; a guest's order then joins the account of its number.
 */
@Service
class Checkout {

    private static final int SHORT_TEXT = 100;
    /** How many orders may wait for their code from one network, and from the networks around it. */
    static final int WAITING_FROM_ONE_PLACE = 3;
    static final int WAITING_FROM_AROUND = 10;
    static final String MANY_WAITING = "Several orders from your network wait for their code. Please type the code of"
            + " one of them, sign in first, or try again in 15 minutes.";
    static final String MANY_UNPAID = "Several orders from your network wait for their payment or their code. Please"
            + " finish one of them first, or try again a little later.";
    private static final int LONG_TEXT = 200;
    /**
     * A guest's browser shows an order until 30 days after it was delivered, cancelled or came back, as a computer
     * that others use too should not show an address for ever. Signing in with the number of the order shows it again.
     */
    static final Duration GUEST_SEES = Duration.ofDays(30);
    static final String SIGN_IN_TO_RETURN = "Please sign in with the number of this order first. Then you can send "
            + "things back, and only you say where the money goes.";
    static final String SIGN_IN_TO_RETURN_PAID = "Please sign in with the number of this order first. Then you can"
            + " send things back.";

    /** The browser that asks: whose cart it has, if any yet, and the account when it is signed in. */
    record Who(@Nullable UUID owner, @Nullable Session session) {}

    /** Where an order goes. "area" is the street, area or landmark, and may be empty. */
    record AddressForm(String name, String house, String area, String city, String state, String pin) {}

    /**
     * The checkout page. "cart" is priced for the PIN code, with the day it arrives. "phone" is the account's number,
     * for a signed-in shopper, who needs no code. "address" is where their latest order went, to start from. "city"
     * and "state" are guessed from the PIN code that was asked for, the town only from a delivery area that is a town.
     * "online" says that the order may be paid online now, as well as in cash at the door.
     */
    record CheckoutPage(CartPage cart, @Nullable String phone, @Nullable AddressForm address, @Nullable String city,
            @Nullable String state, List<String> states, boolean online) {}

    /**
     * "Place order". "key" is new for every checkout and the same when the order is sent again, so that it is placed
     * once. "version" is of the cart and "total" what the page showed: when either changed, the shopper looks again.
     * "pay" is how the order is paid: in cash at the door when it is left out.
     */
    record PlaceOrder(@Nullable UUID key, @Nullable Integer version, @Nullable String total, @Nullable String phone,
            @Nullable String name, @Nullable String house, @Nullable String area, @Nullable String city,
            @Nullable String state, @Nullable String pin, Orders.@Nullable Pay pay) {}

    /**
     * An order that was placed. While it is WAITING, a code is on its way to "phone", another can be asked for after
     * "again" seconds, and the things are held until "until". One that is paid online ("pay") waits for its money
     * instead, once "checked" says that its code was typed, or that the shopper was signed in with its number.
     * "discount" is what its coupon took off, if it had one.
     */
    record Placed(String number, Orders.Status status, String phone, int again, Instant until, Money total,
            @Nullable Discount discount, Arrival arrival, Orders.Pay pay, boolean checked) {}

    /** The coupon an order was placed with, and what it took off its things: the total is after it. */
    record Discount(String coupon, String off) {}

    /**
     * One thing of an order. "returnDays" are the days after delivery it may be sent back, as the page of its product
     * said when it was bought. Once delivered, "returnBy" is the last of them (none with 0 days), and "back" says how it
     * can be sent back today: for any reason, only as one that arrived damaged, wrong or different, or no more. "off"
     * is its share of what the coupon of the order took off, for all of them, when it had one: "sum" is before it.
     */
    record OrderLine(String slug, String name, String colour, String size, @Nullable Picture picture, int quantity,
            String each, String sum, int returnDays, @Nullable LocalDate returnBy, Returns.Back back,
            @Nullable String off) {}

    /** One step of a confirmed order on its way: done, and when, or still to come. */
    record TrackStep(Orders.Status step, boolean done, @Nullable Instant at) {}

    /** The parcel with the courier. "link" follows it on the courier's website, when there is one. */
    record Parcel(String courier, String tracking, @Nullable String link, Instant at) {}

    /** Who cancelled the order, why (when the shop did), and when. */
    record CancelNote(Orders.By by, @Nullable String reason, @Nullable Instant at) {}

    /** One thing of an order by its place in the list of things (the first is 0), and how many of it. */
    record ReturnPick(int position, int quantity) {}

    /** One step of a return on its way: done, and when, or still to come. */
    record ReturnStep(Returns.State step, boolean done, @Nullable Instant at) {}

    /**
     * A return, as its shopper sees it: what comes back, why, the money and where it goes (masked), the courier who
     * collects it, the steps from asked to the money sent, and why it was refused when it was. "reference" is the bank's
     * reference of money sent to a UPI ID or bank account; money that goes back to how an order was paid online has
     * none. canWithdraw says the shopper may still stop it. "creditNote" is the number of its credit note, made when the
     * money was sent, to download.
     */
    record ReturnNote(Returns.State step, List<ReturnPick> things, Returns.@Nullable Reason reason, String words,
            String money, String sentTo, @Nullable Parcel pickup, List<ReturnStep> track,
            @Nullable String refusedBecause, @Nullable String reference, boolean canWithdraw,
            @Nullable String creditNote) {}

    /**
     * What a shopper sends back, why if they like, and where the money goes: a UPI ID, or a bank account typed twice,
     * the IFSC of its branch and the name on it. The money of an order paid online goes back to how it was paid, so
     * nothing is typed for it.
     */
    record ReturnAsk(@Nullable List<ReturnPick> things, Returns.@Nullable Reason reason, @Nullable String words,
            Returns.@Nullable RefundTo refundTo, @Nullable String upi, @Nullable String account,
            @Nullable String accountAgain, @Nullable String ifsc, @Nullable String holder) {

        /** Never the UPI ID or the account, so that no log can hold them by mistake. */
        @Override
        public String toString() {
            return "ReturnAsk" + things + " to " + refundTo;
        }
    }

    /**
     * One order, as its shopper sees it. "track" is the way of a confirmed order, from confirmed to delivered; it is
     * empty for one that was never confirmed. "canCancel" says the shopper may still cancel it. A delivered order can
     * be sent back until "returnBy", when "canReturn" says so; "returning" is its return. "invoice" is the number of
     * its invoice, made when it was packed, to download. "notDelivered" says why the courier could not deliver it, when
     * it could not: then "track" goes as far as the parcel went, and ends with it coming back. "payment" says how it
     * is paid, in words; "pay" is the same for the page, "paid" says that its money came online (also when it goes
     * back since), and "checked" that its code was typed, or the shopper was signed in with its number. "discount" is
     * what its coupon took off, if it had one.
     */
    record OrderPage(String number, Orders.Status status, Instant placedAt, @Nullable Instant until, String phone,
            AddressForm address, List<OrderLine> lines, Money total, @Nullable Discount discount, Arrival arrival,
            String payment, List<TrackStep> track, @Nullable Parcel parcel, @Nullable CancelNote cancelled,
            boolean canCancel, @Nullable LocalDate returnBy, boolean canReturn, @Nullable ReturnNote returning,
            @Nullable String invoice, Orders.@Nullable Undelivered notDelivered, Orders.Pay pay, boolean paid,
            boolean checked) {}

    private static final List<Orders.Status> WAY = List.of(Orders.Status.CONFIRMED, Orders.Status.PACKED,
            Orders.Status.SHIPPED, Orders.Status.OUT, Orders.Status.DELIVERED);
    /** Where an order stops: nothing happens to it any more, but a return. */
    private static final Set<Orders.Status> ENDS = EnumSet.of(Orders.Status.DELIVERED, Orders.Status.BACK,
            Orders.Status.CANCELLED, Orders.Status.LAPSED);

    private final Storefront storefront;
    private final Carts carts;
    private final Orders orders;
    private final Delivery delivery;
    private final Codes codes;
    private final Customers customers;
    private final Settings settings;
    private final Returns returns;
    private final Invoices invoices;
    private final CreditNotes creditNotes;
    private final Networks networks;
    private final Payments payments;
    private final Coupons coupons;
    private final Clock clock;

    Checkout(Storefront storefront, Carts carts, Orders orders, Delivery delivery, Codes codes, Customers customers,
            Settings settings, Returns returns, Invoices invoices, CreditNotes creditNotes, Networks networks,
            Payments payments, Coupons coupons, Clock clock) {
        this.storefront = storefront;
        this.carts = carts;
        this.orders = orders;
        this.delivery = delivery;
        this.codes = codes;
        this.customers = customers;
        this.settings = settings;
        this.returns = returns;
        this.invoices = invoices;
        this.creditNotes = creditNotes;
        this.networks = networks;
        this.payments = payments;
        this.coupons = coupons;
        this.clock = clock;
    }

    /**
     * The checkout page. With a PIN code, it is checked first, and the page says when the things arrive there; without
     * one, the PIN code of the latest order counts, or else the shop's own.
     */
    CheckoutPage page(Who who, @Nullable String pin) {
        var session = who.session();
        var last = session == null ? Optional.<Orders.Address>empty() : orders.lastAddress(session.customer());
        @Nullable Area asked = pin == null || pin.isBlank() ? null : served(pin.strip());
        var cart = who.owner() == null ? new Carts.Cart(0, List.of(), null) : carts.of(who.owner());
        var priced = storefront.priced(cart, asked != null ? asked.pin() : last.map(Orders.Address::pin).orElse(null),
                holding(who), who.owner());
        return new CheckoutPage(priced.page(), session == null ? null : session.phone().shown(),
                last.map(Checkout::form).orElse(null), asked == null || !asked.town() ? null : asked.place(),
                asked == null ? null : States.guess(asked.pin()).orElse(null), States.ALL, payments.on());
    }

    /**
     * Places the order of the cart, once for one key. Its things are held for 15 minutes; a guest gets a code by text,
     * and a signed-in shopper's order is confirmed at once. One paid online waits for its money instead: a guest gets
     * the code all the same, and pays once it is typed. "address" is where the request came from.
     */
    @Transactional
    Placed place(UUID owner, @Nullable Session session, PlaceOrder form, String address) {
        var key = form.key();
        if (key == null) {
            throw new Refused("key", "An order has a key of its own.");
        }
        orders.lock(owner);
        var known = orders.withKey(owner, key);
        if (known.isPresent()) {
            // the same order again, such as after a double tap: the text went with the first one
            var order = known.get();
            return placed(order, order.open() && !order.checked()
                    ? codes.untilNextForOrder(new Phone(order.phone())) : Duration.ZERO);
        }
        boolean online = form.pay() == Orders.Pay.ONLINE;
        if (online && !payments.on()) {
            throw new Refused("pay", Payments.NOT_NOW);
        }

        var phone = form.phone() == null || form.phone().isBlank()
                ? Optional.ofNullable(session).map(Session::phone).orElseThrow(() -> new Refused("phone",
                        "Type a 10-digit mobile number, such as 98765 43210."))
                : Phone.of(form.phone());
        var to = address(form);
        var area = served(to.pin());

        var cart = carts.of(owner);
        if (form.version() == null || form.version() != cart.version()) {
            throw new Refused("cart", "Your cart changed in the meantime. Please look at it again.");
        }
        // the number of a signed-in shopper is theirs: it needs no code
        boolean checked = session != null && session.phone().equals(phone);
        // an order paid online waits for its money, also when it needs no code
        boolean waits = online || !checked;
        var from = networks.of(address);
        if (waits) {
            orders.lockWaiting(phone.number(), from.wide());
        }
        // an order placed before and not confirmed is this one's draft: what it holds can go into this one
        orders.drop(owner);
        if (waits) {
            // and so is one placed for the same phone from another cart. Nobody holds the things of the shop with
            // orders that are never confirmed: a phone has one that waits, and a network a few.
            orders.dropPhone(phone.number());
            var waiting = orders.waiting(from.asker(), from.wide());
            if (!from.laptop()
                    && (waiting.here() >= WAITING_FROM_ONE_PLACE || waiting.around() >= WAITING_FROM_AROUND)) {
                throw new Refused("order", online ? MANY_UNPAID : MANY_WAITING);
            }
        }
        var priced = storefront.priced(cart, area.pin(), Map.of(), owner);
        var total = priced.page().total();
        if (priced.lines().isEmpty() || !same(form.total(), total.door())) {
            // the page showed it in stock: another shopper bought it in the meantime
            var gone = priced.page().lines().stream()
                    .filter(l -> l.stand() == Stand.SOLD_OUT || l.stand() == Stand.FEW).findFirst();
            if (gone.isPresent()) {
                var l = gone.get();
                throw new Refused("cart", quicker(named(l.name(), l.colour(), l.size()), l.most()));
            }
        }
        if (priced.lines().isEmpty()) {
            throw new Refused("cart", "Nothing in your cart can be ordered right now. Please look at it again.");
        }
        var coupon = total.coupon();
        if (coupon != null && coupon.why() != null) {
            // the cart said so: the shopper takes it out, or adds what it asks for
            throw new Refused("coupon", coupon.why() + " " + Coupons.WITHOUT);
        }
        if (!online && total.overCashLimit()) {
            throw new Refused("total", "Cash orders go up to " + Rupees.of(settings.cashLimit())
                    + ". Take something out, or save it for later.");
        }
        if (!same(form.total(), total.door())) {
            throw new Refused("total", "The total is " + Rupees.of(new BigDecimal(total.door()))
                    + " now. Please look at it again before you place the order.");
        }
        var code = priced.coupon();
        if (code != null) {
            // its last use goes to one order, and one order of each number to that number
            coupons.take(code, phone.number());
        }
        var arrives = priced.arrivesOn();
        if (arrives == null) {
            throw new IllegalStateException("A cart with things to order has a day they arrive");
        }

        Orders.Order order;
        try {
            order = orders.place(new Orders.NewOrder(key, owner, session == null ? null : session.customer(),
                    phone.number(), to, priced.lines(), priced.items(), priced.delivery(), arrives,
                    waits ? from.asker() : null, waits ? from.wide() : null,
                    online ? Orders.Pay.ONLINE : Orders.Pay.CASH, checked, priced.coupon(), priced.discount()));
        } catch (Holds.Short s) {
            var named = priced.lines().stream().filter(l -> l.variant() == s.variant()).findFirst()
                    .map(l -> named(l.name(), l.colour(), l.size())).orElse("one of your things");
            throw new Refused("cart", quicker(named, s.left()));
        }
        if (!waits) {
            return placed(confirm(order, owner), Duration.ZERO);
        }
        if (checked) {
            // paid online by a signed-in shopper: on to paying, without a code
            return placed(order, Duration.ZERO);
        }
        return placed(order, codes.sendForOrder(phone, address).again());
    }

    /**
     * A new code for an order that waits; while another may not be sent yet, the last one is to be used. An order paid
     * online whose code was typed needs none.
     */
    Placed code(Who who, String number, String address) {
        var order = mine(who, number);
        if (!order.status().confirmed() && !order.open()) {
            throw new Refused("code", Orders.LATE);
        }
        return placed(order, order.checked() ? Duration.ZERO : again(order, address));
    }

    /**
     * The order of this browser with this number: one of its account when it is signed in, or else one that its guest
     * placed, until 30 days after the order ended.
     */
    Orders.Order mine(Who who, String number) {
        var session = who.session();
        return Orders.number(number).flatMap(orders::withNumber)
                .filter(o -> session != null
                        ? o.owner().equals(who.owner()) || Long.valueOf(session.customer()).equals(o.customer())
                        : o.owner().equals(who.owner()) && guestSees(o))
                .orElseThrow(() -> new NotFound("There is no order " + number + " here."));
    }

    /** A guest's browser shows an order while it is on its way, and for 30 days after it ended. */
    private boolean guestSees(Orders.Order order) {
        if (!ENDS.contains(order.status())) {
            return true;
        }
        var ended = order.at(order.status());
        return (ended == null ? order.placedAt() : ended).isAfter(clock.instant().minus(GUEST_SEES));
    }

    /**
     * Confirms an order whose code was right: its things are sold, and they leave the cart they came from. When its
     * number has an account, a guest's order is in that account at once, wherever it is signed in.
     */
    @Transactional
    Orders.Order confirm(Orders.Order order, @Nullable UUID cart) {
        var done = orders.confirm(order.number());
        bought(done, cart);
        return done;
    }

    /**
     * The code of an order paid online was right: the order is the shopper's, and its money may confirm it now. Asked
     * again, nothing more happens.
     */
    Orders.Order checked(Orders.Order order) {
        return orders.checked(order.number());
    }

    /**
     * The money of an order paid online confirmed it: as for an order whose code was right, its things leave the cart
     * they came from, and a guest's order joins the account of its number. In the transaction that took the money.
     */
    @EventListener
    void paidOnline(Orders.PaidOnline paid) {
        bought(orders.withNumber(paid.number()).orElseThrow(), null);
    }

    private void bought(Orders.Order done, @Nullable UUID cart) {
        var bought = new HashMap<Long, Integer>();
        done.lines().forEach(l -> bought.merge(l.variant(), l.quantity(), Integer::sum));
        carts.bought(cart == null ? done.owner() : cart,
                UUID.nameUUIDFromBytes(("order:" + done.number()).getBytes(StandardCharsets.US_ASCII)), bought,
                done.coupon());
        if (done.customer() == null) {
            customers.find(new Phone(done.phone())).ifPresent(c -> orders.join(done.phone(), c.id()));
        }
    }

    /**
     * Where the shopper pays their order online: the page of the payment gateway, which sends them back to the page
     * of the order in the "shop" after. Only for an order paid online that waits, once its code was typed.
     */
    Payments.Started pay(Who who, String number, URI shop) {
        var order = paidOnline(mine(who, number));
        if (order.paid()) {
            throw new Refused("pay", Payments.PAID);
        }
        if (!order.checked()) {
            throw new Refused("code", Orders.CODE_FIRST);
        }
        return payments.start(order.number(), shop.resolve("/orders/" + order.shown()));
    }

    /** How paying the shopper's order online stands, such as after the gateway sent them back. */
    Payments.Paying paying(Who who, String number) {
        return payments.standing(paidOnline(mine(who, number)).number());
    }

    private static Orders.Order paidOnline(Orders.Order order) {
        if (order.pay() != Orders.Pay.ONLINE) {
            throw new Refused("pay", Orders.AT_THE_DOOR);
        }
        return order;
    }

    /**
     * The orders in a shopper's list, newest first: those of the account when signed in, or else those this browser
     * placed as a guest, until 30 days after they ended. Each is just as its own page shows it.
     */
    List<OrderPage> orders(Who who) {
        var session = who.session();
        return pages(session != null ? orders.ofCustomer(session.customer())
                : who.owner() != null ? orders.ofCart(who.owner()).stream().filter(this::guestSees).toList()
                : List.of());
    }

    /**
     * Every order of a signed-in shopper, oldest first, also those that were never confirmed: for the copy of what the
     * shop keeps about them. Each is just as its own page shows it.
     */
    List<OrderPage> every(Session session) {
        return pages(orders.allOf(session.customer(), session.phone().number()));
    }

    private List<OrderPage> pages(List<Orders.Order> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        var pictures = storefront.pictures(list.stream().flatMap(o -> o.lines().stream()).map(Orders.Line::variant)
                .collect(Collectors.toSet()));
        var ids = list.stream().map(Orders.Order::id).toList();
        var backs = returns.counting(ids);
        var papers = invoices.of(ids);
        var credits = creditNotes.of(backs.values().stream().map(Returns.Return::id).toList());
        return list.stream().map(o -> {
            var back = backs.get(o.id());
            return page(o, pictures, back, papers.get(o.id()), back == null ? null : credits.get(back.id()));
        }).toList();
    }

    Placed placed(Orders.Order order, Duration again) {
        long seconds = (again.toMillis() + 999) / 1000;
        return new Placed(order.shown(), order.status(), new Phone(order.phone()).shown(),
                (int) Math.min(seconds, Integer.MAX_VALUE), order.until(),
                new Money(text(order.items()), text(order.delivery()), text(order.total())), discount(order),
                storefront.arrival(order.arrivesOn()), order.pay(), order.checked());
    }

    /** What the coupon of an order took off, when it had one. */
    private static @Nullable Discount discount(Orders.Order order) {
        var coupon = order.coupon();
        return coupon == null ? null : new Discount(coupon, text(order.discount()));
    }

    OrderPage page(Orders.Order order) {
        var back = returns.counting(List.of(order.id())).get(order.id());
        return page(order, storefront.pictures(order.lines().stream().map(Orders.Line::variant).toList()), back,
                invoices.of(order.id()).orElse(null), back == null ? null : creditNotes.of(back.id()).orElse(null));
    }

    /** The invoice of the shopper's order, once it was packed. */
    Invoices.Bill bill(Who who, String number) {
        return invoices.bill(mine(who, number)).orElseThrow(() -> new NotFound(
                "This order has no invoice yet. It gets one when it is packed, and then it is here to download."));
    }

    /** The credit note of the return of the shopper's order, once its money was sent. */
    CreditNotes.Note creditNote(Who who, String number) {
        var order = mine(who, number);
        var back = returns.counting(List.of(order.id())).get(order.id());
        return (back == null ? Optional.<CreditNotes.Note>empty() : creditNotes.note(back, order))
                .orElseThrow(() -> new NotFound("This order has no credit note. A return gets one when its money is"
                        + " sent, and then it is here to download."));
    }

    private OrderPage page(Orders.Order order, Map<Long, Picture> pictures, Returns.@Nullable Return back,
            Invoices.@Nullable Invoice invoice, CreditNotes.@Nullable CreditNote credit) {
        var lines = order.lines().stream()
                .map(l -> new OrderLine(l.slug(), l.name(), l.colour(), l.size(), pictures.get(l.variant()),
                        l.quantity(), text(l.price()), text(l.price().multiply(BigDecimal.valueOf(l.quantity()))),
                        l.returnDays(), returns.lastDay(order, l), returns.back(order, l),
                        l.discount().signum() > 0 ? text(l.discount()) : null))
                .toList();
        return new OrderPage(order.shown(), order.status(), order.placedAt(),
                order.status() == Orders.Status.WAITING ? order.until() : null, new Phone(order.phone()).shown(),
                form(order.address()), lines, new Money(text(order.items()), text(order.delivery()), text(order.total())),
                discount(order), storefront.arrival(order.arrivesOn()), payment(order), track(order), parcel(order),
                note(order), order.status().cancellable(), returns.lastDay(order),
                back == null && returns.inTime(order), back == null ? null : note(back, credit),
                invoice == null ? null : invoice.number(),
                order.cameBack() == null ? null : order.cameBack().reason(), order.pay(), order.paid(),
                order.checked());
    }

    /** How an order is paid, in words. */
    private static String payment(Orders.Order order) {
        if (order.pay() == Orders.Pay.CASH) {
            return "Cash on delivery";
        }
        return order.paid() ? "Paid online" : order.status() == Orders.Status.WAITING ? "Online, not paid yet"
                : "Online, not paid";
    }

    /** The shopper cancels their order, while it is still in the shop. */
    OrderPage cancel(Who who, String number) {
        var order = mine(who, number);
        return page(orders.cancel(order.number(), Orders.By.SHOPPER, "").order());
    }

    /**
     * The shopper sends things of their delivered order back, within 7 days. Sent twice, it is one return. Only when
     * signed in with the account of the order: a guest's browser may be one that others use too, and they must not
     * say where its money goes, nor send its things back.
     */
    OrderPage giveBack(Who who, String number, ReturnAsk ask) {
        var order = mine(who, number);
        var session = who.session();
        if (session == null || !Long.valueOf(session.customer()).equals(order.customer())) {
            throw new Refused("signIn", Returns.paidOnline(order) ? SIGN_IN_TO_RETURN_PAID : SIGN_IN_TO_RETURN);
        }
        var things = ask.things() == null ? List.<ReturnPick>of() : ask.things();
        if (things.size() > 100 || things.stream().anyMatch(Objects::isNull)) {
            throw new Refused("things", "Please choose again what you send back.");
        }
        var words = ask.words() == null ? "" : tidy(ask.words());
        if (words.length() > 300) {
            throw new Refused("words", "Please keep this under 300 letters.");
        }
        var to = ask.refundTo();
        if (to == null) {
            if (!Returns.paidOnline(order)) {
                throw new Refused("refundTo", "Please choose where the money goes.");
            }
            // back to how it was paid
            to = Returns.RefundTo.SOURCE;
        }
        var payee = Returns.Payee.typed(to, ask.upi(), ask.account(), ask.accountAgain(), ask.ifsc(), ask.holder());
        var items = things.stream().map(t -> new Returns.Item(t.position(), t.quantity())).toList();
        return page(returns.ask(order.number(), new Returns.Ask(items, ask.reason(), words, payee)).order());
    }

    /** The shopper stops their return, while no courier was asked to collect it yet. */
    OrderPage keep(Who who, String number) {
        var order = mine(who, number);
        return page(returns.withdraw(order.number()).order());
    }

    private static List<TrackStep> track(Orders.Order order) {
        if (!order.status().confirmed()) {
            return List.of();
        }
        var way = WAY.stream().map(step -> {
            var at = step == Orders.Status.CONFIRMED ? order.confirmedAt() : order.at(step);
            return new TrackStep(step, at != null, at);
        });
        if (!order.status().undelivered()) {
            return way.toList();
        }
        // not delivered: as far as the parcel went, and then on its way back
        return Stream.concat(way.filter(TrackStep::done),
                Stream.of(new TrackStep(Orders.Status.RETURNING, true, order.at(Orders.Status.RETURNING)))).toList();
    }

    private static @Nullable Parcel parcel(Orders.Order order) {
        var s = order.shipment();
        return s == null ? null : new Parcel(s.courier(), s.tracking(), s.link(), s.handedAt());
    }

    private static ReturnNote note(Returns.Return r, CreditNotes.@Nullable CreditNote credit) {
        var p = r.pickup();
        var f = r.refund();
        var track = List.of(new ReturnStep(Returns.State.ASKED, true, r.askedAt()),
                new ReturnStep(Returns.State.COLLECTING, p != null, p == null ? null : p.at()),
                new ReturnStep(Returns.State.RECEIVED, r.receivedAt() != null, r.receivedAt()),
                new ReturnStep(Returns.State.REFUNDED, f != null, f == null ? null : f.at()));
        return new ReturnNote(r.state(), r.items().stream().map(i -> new ReturnPick(i.position(), i.quantity())).toList(),
                r.reason(), r.words(), text(r.back()), r.sentTo(),
                p == null ? null : new Parcel(p.courier(), p.tracking(), p.link(), p.at()), track,
                r.refusedBecause().isEmpty() ? null : r.refusedBecause(),
                f == null || r.refundTo() == Returns.RefundTo.SOURCE ? null : f.reference(),
                r.state() == Returns.State.ASKED, credit == null ? null : credit.number());
    }

    private static @Nullable CancelNote note(Orders.Order order) {
        var c = order.cancelled();
        if (c == null) {
            return null;
        }
        return new CancelNote(c.by(), c.by() == Orders.By.SHOP ? c.reason() : null,
                order.at(Orders.Status.CANCELLED));
    }

    /** What the waiting orders of this browser hold: its shopper may still buy those. */
    private Map<Long, Integer> holding(Who who) {
        return who.owner() == null ? Map.of() : orders.holding(who.owner());
    }

    /** How long until another code can be sent for a waiting order; a new one is sent when that time is over. */
    private Duration again(Orders.Order order, String address) {
        return order.open() ? codes.sendForOrder(new Phone(order.phone()), address).again() : Duration.ZERO;
    }

    private Area served(String pin) {
        try {
            return delivery.area(pin);
        } catch (NotFound e) {
            throw new Refused("pin", e.getMessage());
        }
    }

    /** The address as typed, tidied: spaces at the ends and runs of spaces go, as do invisible characters. */
    private static Orders.Address address(PlaceOrder form) {
        var name = text(form.name(), "name", SHORT_TEXT, "Please write the name of the person who takes the parcel.");
        var house = text(form.house(), "house", LONG_TEXT, "Please write the house or flat, and the building.");
        var area = form.area() == null ? "" : tidy(form.area());
        if (area.length() > LONG_TEXT) {
            throw new Refused("area", "Please keep this under " + LONG_TEXT + " letters.");
        }
        var city = text(form.city(), "city", SHORT_TEXT, "Please write the town or city.");
        var state = States.named(form.state() == null ? "" : form.state())
                .orElseThrow(() -> new Refused("state", "Please choose the state."));
        var pin = form.pin() == null ? "" : form.pin().strip();
        return new Orders.Address(name, house, area, city, state, pin);
    }

    private static String text(@Nullable String typed, String field, int most, String missing) {
        var text = typed == null ? "" : tidy(typed);
        if (text.isEmpty()) {
            throw new Refused(field, missing);
        }
        if (text.length() > most) {
            throw new Refused(field, "Please keep this under " + most + " letters.");
        }
        return text;
    }

    private static String tidy(String typed) {
        return typed.replaceAll("[\\p{Cc}\\p{Cf}]", " ").strip().replaceAll("\\s+", " ");
    }

    private static boolean same(@Nullable String shown, String total) {
        try {
            return shown != null && new BigDecimal(shown.strip()).compareTo(new BigDecimal(total)) == 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** What to say when another shopper bought the last ones in the meantime; "left" are still there. */
    private static String quicker(String named, int left) {
        return left == 0
                ? "Someone was quicker: " + named + " has just sold out. Please look at your cart again."
                : "Someone was quicker: only " + left + " of " + named + (left == 1 ? " is" : " are")
                        + " left now. Please look at your cart again.";
    }

    /** "Cotton kurta, Yellow, size XL". */
    private static String named(String name, String colour, String size) {
        return name + (colour.isEmpty() ? "" : ", " + colour) + (size.isEmpty() ? "" : ", size " + size);
    }

    private static AddressForm form(Orders.Address a) {
        return new AddressForm(a.name(), a.house(), a.area(), a.city(), a.state(), a.pin());
    }

    private static String text(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }
}

package app.shop.orders;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.stock.Holds;
import app.shop.stock.Stock;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The orders. Placing one holds its things at once; confirming it sells them; one that waits longer than 15 minutes
 * lapses and gives them back. The same key twice is one order, and one cart places one order at a time. A phone has
 * one order at a time that waits for its code, and an order that waits keeps where it was placed from, so that nobody
 * can hold the things of the shop with orders that are never confirmed.
 *
 * <p>A confirmed order is then packed, handed to the courier, taken out for delivery and delivered, one step after the
 * other and never back. Until it leaves the shop it can be cancelled, by its shopper or by the shop, and what it sold
 * can be bought again. A parcel the courier could not deliver comes back to the shop, where its things are checked:
 * what is fine can be bought again. A step asked for again does nothing more, and every step is written down with its
 * time. The shopper gets a text at each step that matters to them.
 *
 * <p>An order paid online waits for its money instead: the money confirms it, once the shopper typed the code texted to
 * its number or was signed in with it. Money that comes a moment after its order lapsed still confirms it, when its
 * things are still there and the shopper placed no order since. Cancelled or not delivered, what was paid goes back:
 * see RefundDue.
 */
@Service
public class Orders {

    /** How long "Place order" holds the things while the code is typed. */
    public static final Duration HELD = Duration.ofMinutes(15);

    /** Said when a code comes after the 15 minutes. */
    public static final String LATE = "The 15 minutes are over. Please place the order again.";

    /** How many waiting orders lapse in one go. The rest lapse a minute later. */
    private static final int LAPSE_AT_ONCE = 100;

    /** How many orders a shopper's list shows: the newest. */
    public static final int LISTED = 50;

    /** Why an account cannot be deleted yet. */
    public static final String STILL_COMING = "An order of yours is on its way. You can delete your account once it is"
            + " delivered, or cancelled.";

    /** The steps of an order on its way to the shopper. */
    private static final Set<Status> COMING = EnumSet.of(Status.CONFIRMED, Status.PACKED, Status.SHIPPED, Status.OUT);

    /**
     * Once this many parcels to a mobile number were refused at the door, the shop calls the shopper before it packs
     * their next order, and packs it only when they say yes on the phone; a no cancels it.
     */
    public static final int CALL_AFTER = 2;

    /** Why an order is not packed before the call. */
    static final String CALL_FIRST = "Please call the shopper first: parcels to this mobile number were refused at"
            + " the door before. Pack it only when they say yes.";

    /** Said to a shopper who wants to cancel an order that has left the shop. */
    public static final String LEFT = "Your order has left our shop, so it cannot be cancelled now. You can refuse the"
            + " parcel at the door: you pay nothing.";

    /**
     * How long an order paid online may wait for its money in all, from when it was placed: each try to pay gives it
     * the time of the try, up to this.
     */
    static final Duration LONGEST = Duration.ofHours(1);

    /**
     * Money that comes up to this long after its order lapsed still confirms it, when its things are still there and
     * its shopper placed no order since. Later money goes back.
     */
    static final Duration REVIVES = Duration.ofHours(1);

    /** Said when an order that is paid in cash at the door is to be paid online. */
    public static final String AT_THE_DOOR = "This order is paid in cash at the door.";

    /** Said when an order paid online is to be paid before the code texted for it was typed. */
    public static final String CODE_FIRST = "Please type the code we texted first.";

    /** Said when an order paid online is to be paid after its time to pay is over. */
    public static final String PAY_LATE = "The time to pay this order is over. Please place it again.";

    public enum Status {
        /** Placed, its things held, waiting for the code from the text; or for its money, when it is paid online. */
        WAITING,
        /**
         * The code was right, or the shopper was signed in: the things are sold and the cash is due at the door. Or
         * the money came, when it is paid online.
         */
        CONFIRMED,
        /** In its box, waiting for the courier. */
        PACKED,
        /** With the courier, who gave the parcel a number of their own. */
        SHIPPED,
        /** Out for delivery: it comes today. */
        OUT,
        /** At the door, and the cash was paid to the courier, unless it was paid online. */
        DELIVERED,
        /** Not delivered, such as refused at the door: the courier brings it back, and nothing is to be paid. */
        RETURNING,
        /** Not delivered, and back in the shop: its things were checked, and what is fine is on the shelf again. */
        BACK,
        /** Cancelled before it left the shop, by its shopper or by the shop: what it sold can be bought again. */
        CANCELLED,
        /** Not confirmed in time, or placed again: what it held can be bought again. */
        LAPSED;

        /** One of the shopper's orders: it was confirmed, whatever happened to it since. */
        public boolean confirmed() {
            return this != WAITING && this != LAPSED;
        }

        /** Still in the shop, so it can be cancelled. */
        public boolean cancellable() {
            return this == CONFIRMED || this == PACKED;
        }

        /** Not delivered: the parcel comes back to the shop, or is back. */
        public boolean undelivered() {
            return this == RETURNING || this == BACK;
        }

        String kept() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Who cancelled an order. */
    public enum By {
        SHOPPER, SHOP;

        String kept() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Who cancelled an order, and why. The shopper's reason may be empty; the shop always says why. */
    public record Cancelled(By by, String reason) {}

    /** Why a parcel was not delivered, as the courier says. */
    public enum Undelivered {
        /** Refused at the door. */
        REFUSED,
        /** Nobody was there to take it, after the courier's tries. */
        AWAY,
        /** The courier could not find the address. */
        ADDRESS,
        /** Another reason, which the shop writes down. */
        OTHER;

        String kept() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * A parcel that was not delivered: why, the shop's own words, which its shopper never reads, and when it was said.
     * Once it is back and checked, "fine" says how many of each thing of the order, by its place in the order, went
     * back on the shelf, and "damage" what was missing or not fine; until then "fine" is empty.
     */
    public record CameBack(Undelivered reason, String words, Instant saidAt, @Nullable Instant checkedAt,
            List<Integer> fine, String damage) {}

    /** The parcels of other orders to the same mobile number that came back, and how many of those were refused. */
    public record Refusals(int back, int refused) {

        public static final Refusals NONE = new Refusals(0, 0);
    }

    /**
     * The call before packing of an order whose mobile number had CALL_AFTER parcels or more refused at the door:
     * "saidYes" is when the shopper said yes on the phone, and null until they did.
     */
    public record Call(@Nullable Instant saidYes) {

        /** Not packed until the shopper says yes. */
        public boolean due() {
            return saidYes == null;
        }
    }

    /** The parcel with the courier: the courier, their number for it, and the page where it can be followed. */
    public record Shipment(String courier, String tracking, @Nullable String link, Instant handedAt) {}

    /** A step an order took, and when. The first is WAITING: when it was placed. */
    public record Step(Status status, Instant at) {}

    /** What a step did: the order as it is now, and whether it moved. A step taken already does nothing more. */
    public record Moved(Order order, boolean moved) {}

    /** How an order is paid. */
    public enum Pay {
        /** In cash, to the courier at the door. */
        CASH,
        /** Online, on the page of the payment gateway, before anything is sent: its money confirms the order. */
        ONLINE;

        String kept() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** The money of an order paid online confirmed it. Published inside that transaction. */
    public record PaidOnline(long number) {}

    /**
     * An order that was paid online was cancelled, or not delivered: what was paid and not sent back yet goes back to
     * how it was paid. Published inside that transaction.
     */
    public record RefundDue(long number) {}

    /** Where an order goes, and who takes it. "area" is the street, area or landmark, and may be empty. */
    public record Address(String name, String house, String area, String city, String state, String pin) {}

    /**
     * One thing of an order, as it was bought; "price" is each. "returnDays" are the days after delivery it may be sent
     * back, as the page of its product said then: with 0 only when it came damaged, wrong or different (see Returns).
     * "discount" is its share of what the coupon of the order took off, for all of them.
     */
    public record Line(long variant, String slug, String name, String colour, String size, String sku, int quantity,
            BigDecimal price, int returnDays, BigDecimal discount) {

        /** What "count" of them cost, less their share of the discount. */
        public BigDecimal paid(int count) {
            return price.multiply(BigDecimal.valueOf(count)).subtract(off(count));
        }

        /**
         * The share of the discount of "count" of them: all of it for all of them, else their part of it, rounded up
         * to the paisa, so that what goes back for them in parts never comes to more than was paid.
         */
        public BigDecimal off(int count) {
            return count == quantity ? discount
                    : discount.multiply(BigDecimal.valueOf(count)).divide(BigDecimal.valueOf(quantity), 2,
                            RoundingMode.UP);
        }

        /** The same thing, with this share of a discount. */
        public Line discounted(BigDecimal share) {
            return new Line(variant, slug, name, colour, size, sku, quantity, price, returnDays, share);
        }
    }

    /**
     * An order to place: the key "Place order" was sent with, the cart it comes from, the account when the shopper is
     * signed in, the phone as +91 and ten digits, and the money: "items", less the "discount" its "coupon" takes off,
     * and "delivery" add up to what is paid, and the lines have their shares of the discount. One that is to wait for
     * its code, or for its money, has where it was placed from: hashes of the network and of the networks around it.
     * "pay" is how it is paid; "checked" says that the shopper is signed in with its number, so it needs no code.
     */
    public record NewOrder(UUID key, UUID owner, @Nullable Long customer, String phone, Address address,
            List<Line> lines, BigDecimal items, BigDecimal delivery, LocalDate arrivesOn, @Nullable String asker,
            @Nullable String wide, Pay pay, boolean checked, @Nullable String coupon, BigDecimal discount) {}

    /** The orders that wait for their code from one network, and from the networks around it. */
    public record Waiting(int here, int around) {}

    /**
     * An order. "open" says that it waits and its 15 minutes are not over. "steps" are those it took, oldest first;
     * "shipment" is there once it was handed to the courier, "cancelled" once it was cancelled, and "cameBack" once its
     * parcel was not delivered. "pay" is how it is paid; "paid" says that its money came online, also when it went back
     * since. "checked" says that the shopper typed the code texted to its number, or was signed in with it. "coupon" is
     * the code it was placed with, if any, and "discount" what that took off its things: "total" is the things, less
     * the discount, and the delivery.
     */
    public record Order(long id, long number, UUID owner, @Nullable Long customer, String phone, Address address,
            List<Line> lines, BigDecimal items, BigDecimal delivery, BigDecimal total, LocalDate arrivesOn,
            Status status, boolean open, Instant until, Instant placedAt, @Nullable Instant confirmedAt,
            List<Step> steps, @Nullable Shipment shipment, @Nullable Cancelled cancelled,
            @Nullable CameBack cameBack, Pay pay, boolean paid, boolean checked, @Nullable String coupon,
            BigDecimal discount) {

        /** As a shopper reads it out: 123-456-789. */
        public String shown() {
            return Orders.shown(number);
        }

        /** When the order took this step, or null when it did not (yet). */
        public @Nullable Instant at(Status step) {
            Instant at = null;
            for (var s : steps) {
                if (s.status() == step) {
                    at = s.at();
                }
            }
            return at;
        }

        private Order with(List<Line> things, List<Step> taken, @Nullable Shipment parcel, @Nullable CameBack back,
                Pay how, boolean settled) {
            return new Order(id, number, owner, customer, phone, address, things, items, delivery, total, arrivesOn,
                    status, open, until, placedAt, confirmedAt, taken, parcel, cancelled, back, how, settled, checked,
                    coupon, discount);
        }
    }

    /** One page of a list of orders, and how many there are in all. */
    public record Listed(List<Order> orders, int total) {}

    private record Head(long id, Status status, UUID hold, boolean open) {}

    /** How an order is paid, whether its money came online, and whether its number was checked. */
    private record Money(Pay pay, boolean paid, boolean checked) {}

    private final JdbcClient jdbc;
    private final Holds holds;
    private final OrderTexts texts;
    private final Invoices invoices;
    private final Stock stock;
    private final ApplicationEventPublisher events;
    private final SecureRandom random = new SecureRandom();

    Orders(JdbcClient jdbc, Holds holds, OrderTexts texts, Invoices invoices, Stock stock,
            ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.holds = holds;
        this.texts = texts;
        this.invoices = invoices;
        this.stock = stock;
        this.events = events;
    }

    /** One order at a time for one cart: a second tap waits for the first, and then finds its order by the key. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(UUID owner) {
        lock("orders:" + owner);
    }

    /**
     * One order at a time that is to wait for a code to this phone, or that comes from these networks ("wide"), so
     * that two at once cannot both get past the limits. Taken after {@link #lock(UUID)} and before anything else.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockWaiting(String phone, String wide) {
        lock("orders-phone:" + phone);
        lock("orders-network:" + wide);
    }

    public Optional<Order> withKey(UUID owner, UUID key) {
        return jdbc.sql("select number from orders where owner = :o and key = :k")
                .param("o", owner).param("k", key).query(Long.class).optional().flatMap(this::withNumber);
    }

    public Optional<Order> withNumber(long number) {
        return jdbc.sql("""
                select *, status = 'waiting' and until > now() as open from orders where number = :n
                """)
                .param("n", number)
                .query((rs, n) -> order(rs))
                .optional()
                .map(o -> complete(List.of(o)).getFirst());
    }

    /**
     * The orders of an account, newest first, from every browser it signed in on and those its number confirmed as a
     * guest. Only confirmed ones: one that waits for its code is not an order yet.
     */
    public List<Order> ofCustomer(long customer) {
        return complete(jdbc.sql("""
                select *, false as open from orders
                where customer_id = :c and confirmed_at is not null
                order by placed_at desc, id desc
                limit :most
                """)
                .param("c", customer)
                .param("most", LISTED)
                .query((rs, n) -> order(rs))
                .list());
    }

    /**
     * Every order of an account, oldest first, also one that was never confirmed, and those its number confirmed as a
     * guest since it last signed in: for the copy of what the shop keeps about its shopper.
     */
    public List<Order> allOf(long customer, String phone) {
        return complete(jdbc.sql("""
                select *, status = 'waiting' and until > now() as open from orders
                where customer_id = :c
                   or customer_id is null and phone = :p and confirmed_at is not null and hidden_at is null
                order by placed_at, id
                """)
                .param("c", customer)
                .param("p", phone)
                .query((rs, n) -> order(rs))
                .list());
    }

    /** The confirmed orders placed from one cart, such as a guest's, newest first. */
    public List<Order> ofCart(UUID owner) {
        return complete(jdbc.sql("""
                select *, false as open from orders
                where owner = :o and confirmed_at is not null and hidden_at is null
                order by placed_at desc, id desc
                limit :most
                """)
                .param("o", owner)
                .param("most", LISTED)
                .query((rs, n) -> order(rs))
                .list());
    }

    /**
     * The orders a phone confirmed as a guest join the account of that phone, so that they are there wherever it
     * signs in. An order placed while signed in stays with its account, even when it went to another number, such as
     * a gift. Orders kept only for the law never join: their account was deleted. Says how many joined.
     */
    @Transactional
    public int join(String phone, long customer) {
        return jdbc.sql("""
                update orders set customer_id = :c
                where phone = :p and customer_id is null and confirmed_at is not null and hidden_at is null
                """)
                .param("c", customer)
                .param("p", phone)
                .update();
    }

    /** Where the latest order of an account went, to start the next one from. */
    public Optional<Address> lastAddress(long customer) {
        return jdbc.sql("""
                select name, house, area, city, state, pin from orders
                where customer_id = :c and status <> 'lapsed'
                order by placed_at desc limit 1
                """)
                .param("c", customer)
                .query((rs, n) -> new Address(rs.getString("name"), rs.getString("house"), rs.getString("area"),
                        rs.getString("city"), rs.getString("state"), rs.getString("pin")))
                .optional();
    }

    /** What the waiting orders of a cart hold, by variant. Its shopper may still buy those: they are theirs. */
    public Map<Long, Integer> holding(UUID owner) {
        var held = new HashMap<Long, Integer>();
        jdbc.sql("""
                select i.variant_id, sum(i.quantity) as quantity
                from order_item i join orders o on o.id = i.order_id
                where o.owner = :o and o.status = 'waiting'
                group by i.variant_id
                """)
                .param("o", owner)
                .query(rs -> {
                    held.put(rs.getLong("variant_id"), rs.getInt("quantity"));
                });
        return held;
    }

    /** The waiting orders of a cart lapse now, such as when its shopper places another one instead. */
    @Transactional
    public void drop(UUID owner) {
        jdbc.sql("select id, status, hold, false as open from orders where owner = :o and status = 'waiting' for update")
                .param("o", owner)
                .query((rs, n) -> head(rs))
                .list()
                .forEach(this::end);
    }

    /**
     * The waiting orders of a phone lapse now, whatever cart they came from: an order placed for the same phone is the
     * newer one. One that is being confirmed or dropped right now is left to that.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void dropPhone(String phone) {
        jdbc.sql("""
                select id, status, hold, false as open from orders
                where phone = :p and status = 'waiting'
                for update skip locked
                """)
                .param("p", phone)
                .query((rs, n) -> head(rs))
                .list()
                .forEach(this::end);
    }

    /** Whether an order of an account, or one its number confirmed as a guest, is still on its way to the shopper. */
    public boolean onItsWay(long customer, String phone) {
        return jdbc.sql("""
                select exists (
                  select 1 from orders
                  where (customer_id = :c or customer_id is null and phone = :p) and hidden_at is null
                    and status in ('confirmed', 'packed', 'shipped', 'out')
                )
                """)
                .param("c", customer)
                .param("p", phone)
                .query(Boolean.class)
                .single();
    }

    /**
     * The orders of an account that is deleted, and those its number placed as a guest, are kept only for the law from
     * now on: they belong to no account or cart any more, and the shop never shows them again, not even to somebody
     * who gets the same mobile number later. Those that wait for their code lapse first. Refused while one of them is
     * on its way, such as one that was confirmed at this very moment. Says which orders are kept.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Long> hide(long customer, UUID owner, String phone) {
        drop(owner);
        dropPhone(phone);
        var hidden = jdbc.sql("""
                update orders set customer_id = null, owner = gen_random_uuid(), hidden_at = now()
                where (customer_id = :c or customer_id is null and phone = :p) and hidden_at is null
                returning id, status
                """)
                .param("c", customer)
                .param("p", phone)
                .query((rs, n) -> Map.entry(rs.getLong("id"), status(rs.getString("status"))))
                .list();
        if (hidden.stream().anyMatch(h -> COMING.contains(h.getValue()))) {
            throw new Refused("account", STILL_COMING);
        }
        return hidden.stream().map(Map.Entry::getKey).toList();
    }

    /** How many orders wait for their code from a network ("asker"), and from the networks around it ("wide"). */
    public Waiting waiting(String asker, String wide) {
        return jdbc.sql("""
                select count(*) filter (where asker = :asker) as here, count(*) as around
                from orders
                where status = 'waiting' and until > now() and wide = :wide
                """)
                .param("asker", asker)
                .param("wide", wide)
                .query((rs, n) -> new Waiting(rs.getInt("here"), rs.getInt("around")))
                .single();
    }

    /**
     * Places an order and holds its things; it waits for its code, or for its money when it is paid online. Throws
     * Holds.Short when one has too few left.
     */
    @Transactional
    public Order place(NewOrder o) {
        if (o.lines().isEmpty()) {
            throw new IllegalArgumentException("An order without things");
        }
        var shares = o.lines().stream().map(Line::discount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (shares.compareTo(o.discount()) != 0) {
            throw new IllegalArgumentException("Shares of a discount that do not add up to it");
        }
        long number = freshNumber();
        var address = o.address();
        var total = o.items().subtract(o.discount()).add(o.delivery());
        var placed = jdbc.sql("""
                insert into orders (number, key, owner, customer_id, phone, name, house, area, city, state, pin, items,
                                    delivery, total, arrives_on, until, asker, wide, checked_at, coupon, discount)
                values (:number, :key, :owner, :customer, :phone, :name, :house, :area, :city, :state, :pin, :items,
                        :delivery, :total, :arrives, now() + make_interval(mins => :minutes), :asker, :wide,
                        case when :checked then now() end, :coupon, :discount)
                returning id, hold
                """)
                .param("number", number)
                .param("key", o.key())
                .param("owner", o.owner())
                .param("customer", o.customer())
                .param("phone", o.phone())
                .param("name", address.name())
                .param("house", address.house())
                .param("area", address.area())
                .param("city", address.city())
                .param("state", address.state())
                .param("pin", address.pin())
                .param("items", o.items())
                .param("delivery", o.delivery())
                .param("total", total)
                .param("arrives", o.arrivesOn())
                .param("minutes", (int) HELD.toMinutes())
                .param("asker", o.asker())
                .param("wide", o.wide())
                .param("checked", o.checked())
                .param("coupon", o.coupon())
                .param("discount", o.discount())
                .query((rs, n) -> new Head(rs.getLong("id"), Status.WAITING, rs.getObject("hold", UUID.class), true))
                .single();
        var wanted = new HashMap<Long, Integer>();
        int position = 0;
        for (var line : o.lines()) {
            jdbc.sql("""
                    insert into order_item (order_id, position, variant_id, slug, name, colour, size, sku, quantity,
                                            price, return_days, discount)
                    values (:order, :position, :variant, :slug, :name, :colour, :size, :sku, :quantity, :price, :days,
                            :discount)
                    """)
                    .param("order", placed.id())
                    .param("position", position++)
                    .param("variant", line.variant())
                    .param("slug", line.slug())
                    .param("name", line.name())
                    .param("colour", line.colour())
                    .param("size", line.size())
                    .param("sku", line.sku())
                    .param("quantity", line.quantity())
                    .param("price", line.price())
                    .param("days", line.returnDays())
                    .param("discount", line.discount())
                    .update();
            wanted.merge(line.variant(), line.quantity(), Integer::sum);
        }
        jdbc.sql("insert into payment (order_id, amount, method) values (:order, :amount, :method)")
                .param("order", placed.id()).param("amount", total).param("method", o.pay().kept())
                .update();
        history(placed.id(), "placed");
        holds.hold(placed.hold(), wanted);
        return withNumber(number).orElseThrow();
    }

    /**
     * Confirms an order that waits: its things are sold, and the cash is due at the door. Asked again, it stays
     * confirmed. Refused once its 15 minutes are over. Only its money confirms an order paid online: see paid.
     */
    @Transactional
    public Order confirm(long number) {
        var head = locked(number);
        if (head.status().confirmed()) {
            return withNumber(number).orElseThrow();
        }
        if (money(head.id()).pay() == Pay.ONLINE) {
            throw new IllegalStateException("Order " + number + " is paid online: its money confirms it");
        }
        if (!head.open()) {
            throw new Refused("code", LATE);
        }
        if (!holds.sell(head.hold())) {
            throw new IllegalStateException("Order " + number + " waits, but holds nothing");
        }
        jdbc.sql("""
                update orders set status = 'confirmed', confirmed_at = now(), checked_at = coalesce(checked_at, now()),
                                  asker = null, wide = null
                where id = :id
                """)
                .param("id", head.id()).update();
        jdbc.sql("update payment set status = 'due', changed_at = now() where order_id = :id")
                .param("id", head.id()).update();
        history(head.id(), "confirmed");
        var order = withNumber(number).orElseThrow();
        texts.placed(order);
        return order;
    }

    /**
     * The shopper typed the right code for an order paid online: it is theirs, so its money may confirm it now. Asked
     * again, nothing more happens.
     */
    @Transactional
    public Order checked(long number) {
        var head = locked(number);
        jdbc.sql("update orders set checked_at = now() where id = :id and checked_at is null")
                .param("id", head.id()).update();
        return withNumber(number).orElseThrow();
    }

    /**
     * An order paid online waits for its money until then, such as while its shopper pays on the gateway's page: its
     * things stay held so long, but never longer than an hour after it was placed. Refused when it is not to be paid
     * online, its code was not typed yet, or its time to pay is over. Called inside the transaction of the try to pay.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void waitFor(long number, Instant until) {
        var head = locked(number);
        var money = money(head.id());
        if (money.pay() != Pay.ONLINE) {
            throw new Refused("pay", AT_THE_DOOR);
        }
        if (!money.checked()) {
            throw new Refused("code", CODE_FIRST);
        }
        if (head.status() != Status.WAITING || !head.open()) {
            throw new Refused("pay", PAY_LATE);
        }
        int longer = jdbc.sql("""
                update orders set until = greatest(until, :until)
                where id = :id and :until <= placed_at + make_interval(mins => :longest)
                """)
                .param("until", Timestamp.from(until))
                .param("id", head.id())
                .param("longest", (int) LONGEST.toMinutes())
                .update();
        if (longer == 0) {
            throw new Refused("pay", PAY_LATE);
        }
    }

    /**
     * The money of an order paid online came: it confirms the order, and the shopper gets a text. One that lapsed up to
     * an hour before is confirmed all the same when its things are all still there and its shopper placed no order
     * since. False when the money cannot confirm it, such as for an order that was paid already, cancelled, or not
     * checked: the caller sends the money back. Called inside the transaction that takes the money.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean paid(long number) {
        var head = locked(number);
        var money = money(head.id());
        if (money.pay() != Pay.ONLINE || money.paid() || !money.checked()) {
            return false;
        }
        boolean lapsed = head.status() == Status.LAPSED;
        if (lapsed && !(revivable(head.id()) && holds.again(head.hold()))) {
            return false;
        }
        if (!lapsed && head.status() != Status.WAITING) {
            return false;
        }
        if (!holds.sell(head.hold())) {
            if (lapsed) {
                throw new IllegalStateException("Order " + number + " took its things again, but cannot sell them");
            }
            return false;
        }
        jdbc.sql("""
                update orders set status = 'confirmed', confirmed_at = now(), asker = null, wide = null where id = :id
                """)
                .param("id", head.id()).update();
        jdbc.sql("update payment set status = 'paid', changed_at = now() where order_id = :id")
                .param("id", head.id()).update();
        history(head.id(), "confirmed");
        texts.placed(withNumber(number).orElseThrow());
        events.publishEvent(new PaidOnline(number));
        return true;
    }

    /**
     * Tells the shopper that money paid online for this order goes back, such as money that came too late or twice.
     * "amount" is what goes back.
     */
    @Transactional
    public void moneyBack(long number, BigDecimal amount) {
        texts.moneyBack(withNumber(number).orElseThrow(), amount);
    }

    /**
     * The things are in their box, waiting for the courier, and the order has its invoice: it goes in the box. The
     * shopper gets no text: nothing changes for them.
     */
    @Transactional
    public Moved pack(long number) {
        var head = locked(number);
        if (head.status() == Status.PACKED) {
            return unmoved(number);
        }
        allowed(head, Status.PACKED, Status.CONFIRMED);
        var call = calls(List.of(head.id())).get(head.id());
        if (call != null && call.due()) {
            throw new Refused("call", CALL_FIRST);
        }
        invoices.issue(head.id());
        move(head, Status.PACKED);
        return new Moved(withNumber(number).orElseThrow(), true);
    }

    /**
     * The shopper of an order that waits for the call before packing said yes on the phone: it may be packed now.
     * "staff" is who called. Said again, it does nothing more. A no is a cancel by the shop, with why.
     */
    @Transactional
    public Moved saidYes(long number, long staff) {
        var head = locked(number);
        var call = calls(List.of(head.id())).get(head.id());
        if (call != null && !call.due()) {
            return unmoved(number);
        }
        if (head.status() == Status.PACKED) {
            throw new Refused("step", "This order was packed already.");
        }
        allowed(head, Status.PACKED, Status.CONFIRMED);
        if (call == null) {
            throw new Refused("call", "This order needs no call: it may be packed as it is.");
        }
        jdbc.sql("insert into order_call (order_id, yes_by) values (:id, :staff)")
                .param("id", head.id()).param("staff", staff).update();
        return new Moved(withNumber(number).orElseThrow(), true);
    }

    /**
     * Handed to the courier, who gave the parcel a number of their own; the shopper gets it by text, with the page
     * where it can be followed. One number is one parcel. "courier", "tracking" and "link" come tidied.
     */
    @Transactional
    public Moved ship(long number, String courier, String tracking, @Nullable String link) {
        if (courier.isEmpty() || courier.length() > 60 || !tracking.matches("[A-Za-z0-9-]{4,40}")
                || link != null && !link.matches("https://\\S{1,292}")) {
            throw new IllegalArgumentException("A parcel as the admin website does not send it");
        }
        var head = locked(number);
        if (head.status() == Status.SHIPPED) {
            var order = withNumber(number).orElseThrow();
            var parcel = Objects.requireNonNull(order.shipment(), "A parcel with the courier has a number");
            if (parcel.courier().equals(courier) && parcel.tracking().equals(tracking)
                    && Objects.equals(parcel.link(), link)) {
                return new Moved(order, false);
            }
            throw new Refused("tracking", "This order was handed to " + parcel.courier() + " already, with the number "
                    + parcel.tracking() + ".");
        }
        allowed(head, Status.SHIPPED, Status.PACKED);
        var other = jdbc.sql("""
                select o.number from shipment s join orders o on o.id = s.order_id
                where lower(s.courier) = lower(:courier) and upper(s.tracking) = upper(:tracking)
                """)
                .param("courier", courier)
                .param("tracking", tracking)
                .query(Long.class)
                .optional();
        if (other.isPresent()) {
            throw new Refused("tracking", "This number is already on order " + shown(other.get()) + ".");
        }
        jdbc.sql("insert into shipment (order_id, courier, tracking, link) values (:order, :courier, :tracking, :link)")
                .param("order", head.id())
                .param("courier", courier)
                .param("tracking", tracking)
                .param("link", link)
                .update();
        move(head, Status.SHIPPED);
        var order = withNumber(number).orElseThrow();
        texts.shipped(order, Objects.requireNonNull(order.shipment()));
        return new Moved(order, true);
    }

    /** Out for delivery: it comes today, and the shopper keeps the cash ready. */
    @Transactional
    public Moved out(long number) {
        var head = locked(number);
        if (head.status() == Status.OUT) {
            return unmoved(number);
        }
        allowed(head, Status.OUT, Status.SHIPPED);
        move(head, Status.OUT);
        var order = withNumber(number).orElseThrow();
        texts.out(order);
        return new Moved(order, true);
    }

    /** At the door: the courier has the parcel's cash, and pays it to the shop later; or it was paid online. */
    @Transactional
    public Moved deliver(long number) {
        var head = locked(number);
        if (head.status() == Status.DELIVERED) {
            return unmoved(number);
        }
        allowed(head, Status.DELIVERED, Status.SHIPPED, Status.OUT);
        move(head, Status.DELIVERED);
        jdbc.sql("update payment set status = 'collected', changed_at = now() where order_id = :id and method = 'cash'")
                .param("id", head.id()).update();
        var order = withNumber(number).orElseThrow();
        texts.delivered(order);
        return new Moved(order, true);
    }

    /**
     * Cancelled before it left the shop: what it sold can be bought again, and nothing is to be paid; what was paid
     * online goes back. The shop always says why, and its shopper reads it; the shopper's own reason may be empty.
     * "reason" comes tidied. An invoice made at packing stays, marked cancelled.
     */
    @Transactional
    public Moved cancel(long number, By by, String reason) {
        if (by == By.SHOP && reason.isEmpty() || reason.length() > 300) {
            throw new IllegalArgumentException("A reason as the admin website does not send it");
        }
        var head = locked(number);
        if (head.status() == Status.CANCELLED) {
            return unmoved(number);
        }
        if (by == By.SHOPPER && (head.status() == Status.SHIPPED || head.status() == Status.OUT)) {
            throw new Refused("step", LEFT);
        }
        allowed(head, Status.CANCELLED, Status.CONFIRMED, Status.PACKED);
        boolean paid = money(head.id()).paid();
        holds.cancel(head.hold());
        if (head.status() == Status.PACKED) {
            invoices.cancel(head.id());
        }
        jdbc.sql("update orders set status = 'cancelled', cancelled_by = :by, cancel_reason = :reason where id = :id")
                .param("by", by.kept()).param("reason", reason).param("id", head.id()).update();
        voided(head.id());
        history(head.id(), Status.CANCELLED.kept());
        var order = withNumber(number).orElseThrow();
        texts.cancelled(order, by, reason);
        if (paid) {
            events.publishEvent(new RefundDue(number));
        }
        return new Moved(order, true);
    }

    /**
     * Not delivered: refused at the door, nobody there, or an address the courier could not find. The courier brings
     * the parcel back; nothing is to be paid, and what was paid online goes back. The invoice made at packing stays,
     * marked cancelled. The shopper gets a text. "words" come tidied: they are the shop's own, which the shopper never reads, and needed for OTHER.
     */
    @Transactional
    public Moved notDelivered(long number, Undelivered reason, String words, long staff) {
        if (reason == Undelivered.OTHER && words.isEmpty() || words.length() > 300) {
            throw new IllegalArgumentException("Words as the admin website does not send them");
        }
        var head = locked(number);
        if (head.status() == Status.RETURNING) {
            return unmoved(number);
        }
        allowed(head, Status.RETURNING, Status.SHIPPED, Status.OUT);
        jdbc.sql("insert into parcel_back (order_id, reason, words, said_by) values (:order, :reason, :words, :staff)")
                .param("order", head.id())
                .param("reason", reason.kept())
                .param("words", words)
                .param("staff", staff)
                .update();
        invoices.cancel(head.id());
        boolean paid = money(head.id()).paid();
        voided(head.id());
        move(head, Status.RETURNING);
        var order = withNumber(number).orElseThrow();
        texts.notDelivered(order, reason);
        if (paid) {
            events.publishEvent(new RefundDue(number));
        }
        return new Moved(order, true);
    }

    /**
     * The parcel that was not delivered is back, and its things were checked: "fine" says how many of each thing of
     * the order, by its place in the order, are fine, and those go back on the shelf. "damage" says what was missing or
     * not fine; it is needed when anything was. It comes tidied. The shopper gets no text: nothing changes for them.
     */
    @Transactional
    public Moved back(long number, List<Integer> fine, String damage, long staff) {
        if (damage.length() > 300) {
            throw new IllegalArgumentException("Words as the admin website does not send them");
        }
        var head = locked(number);
        if (head.status() == Status.BACK) {
            return unmoved(number);
        }
        allowed(head, Status.BACK, Status.RETURNING);
        var lines = withNumber(number).orElseThrow().lines();
        if (fine.size() != lines.size()) {
            throw new Refused("fine", "Please say for each thing of the order how many are fine.");
        }
        var shelf = new HashMap<Long, Integer>();
        boolean whole = true;
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            int n = fine.get(i);
            if (n < 0 || n > line.quantity()) {
                throw new Refused("fine", line.name() + ": the order has " + line.quantity() + ", so 0 to "
                        + line.quantity() + " of it can be fine.");
            }
            whole &= n == line.quantity();
            if (n > 0) {
                shelf.merge(line.variant(), n, Integer::sum);
            }
        }
        if (!whole && damage.isEmpty()) {
            throw new Refused("damage", "Please write what was missing or not fine.");
        }
        for (int i = 0; i < lines.size(); i++) {
            jdbc.sql("insert into parcel_back_item (order_id, position, fine) values (:order, :position, :fine)")
                    .param("order", head.id()).param("position", i).param("fine", fine.get(i)).update();
        }
        jdbc.sql("update parcel_back set checked_by = :staff, checked_at = now(), damage = :damage where order_id = :order")
                .param("staff", staff).param("damage", damage).param("order", head.id()).update();
        if (!shelf.isEmpty()) {
            stock.putBack(shelf);
        }
        move(head, Status.BACK);
        return new Moved(withNumber(number).orElseThrow(), true);
    }

    /**
     * The calls before packing of these orders: those whose mobile number had CALL_AFTER parcels or more refused at the
     * door, with the yes when it was said. Orders that need no call are left out, whatever their step, and so are those
     * paid online: their money came already.
     */
    public Map<Long, Call> calls(Collection<Long> orderIds) {
        var found = new HashMap<Long, Call>();
        var refused = new ArrayList<>(refusals(orderIds).entrySet().stream()
                .filter(e -> e.getValue().refused() >= CALL_AFTER).map(Map.Entry::getKey).toList());
        if (!refused.isEmpty()) {
            refused.removeAll(jdbc.sql("select order_id from payment where order_id in (:ids) and method = 'online'")
                    .param("ids", refused)
                    .query(Long.class)
                    .list());
        }
        if (refused.isEmpty()) {
            return found;
        }
        refused.forEach(id -> found.put(id, new Call(null)));
        jdbc.sql("select order_id, yes_at from order_call where order_id in (:ids)")
                .param("ids", refused)
                .query(rs -> {
                    found.put(rs.getLong("order_id"), new Call(rs.getTimestamp("yes_at").toInstant()));
                });
        return found;
    }

    /**
     * For each of these orders, the parcels of other orders to the same mobile number that came back, and how many of
     * those were refused at the door. Orders whose number has none are left out.
     */
    public Map<Long, Refusals> refusals(Collection<Long> orderIds) {
        var found = new HashMap<Long, Refusals>();
        if (orderIds.isEmpty()) {
            return found;
        }
        jdbc.sql("""
                select l.id, count(*) as back, count(*) filter (where b.reason = 'refused') as refused
                from orders l
                join orders o on o.phone = l.phone and o.id <> l.id and o.hidden_at is null
                join parcel_back b on b.order_id = o.id
                where l.id in (:ids)
                group by l.id
                """)
                .param("ids", orderIds)
                .query(rs -> {
                    found.put(rs.getLong("id"), new Refusals(rs.getInt("back"), rs.getInt("refused")));
                });
        return found;
    }

    /**
     * One page of the orders of a step, or of all confirmed ones when "step" is null, that have the words in their
     * number, phone, name, town or PIN code. Those still to be done come oldest first, so that what waits longest is
     * done first; the others newest first.
     */
    public Listed listed(@Nullable Status step, String words, int offset, int limit) {
        if (step == Status.WAITING || step == Status.LAPSED) {
            return new Listed(List.of(), 0);
        }
        var typed = words.strip().toLowerCase(Locale.ROOT);
        var digits = typed.replaceAll("[\\s+-]", "");
        var where = """
                where confirmed_at is not null
                  and (cast(:step as text) is null or status = :step)
                  and (:typed = ''
                       or :digits ~ '^[0-9]{3,}$' and (cast(number as text) like :digits || '%'
                                                     or phone like '%' || :digits || '%' or pin = :digits)
                       or lower(name) like '%' || :like || '%' escape '\\'
                       or lower(city) like '%' || :like || '%' escape '\\')
                """;
        boolean todo = step != null && step.confirmed() && step != Status.DELIVERED && step != Status.CANCELLED
                && step != Status.BACK;
        var like = typed.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        int total = jdbc.sql("select count(*) from orders " + where)
                .param("step", step == null ? null : step.kept(), java.sql.Types.VARCHAR)
                .param("typed", typed).param("digits", digits).param("like", like)
                .query(Integer.class).single();
        var page = complete(jdbc.sql("select *, false as open from orders " + where
                        + (todo ? " order by confirmed_at, id" : " order by confirmed_at desc, id desc")
                        + " offset :offset limit :limit")
                .param("step", step == null ? null : step.kept(), java.sql.Types.VARCHAR)
                .param("typed", typed).param("digits", digits).param("like", like)
                .param("offset", offset).param("limit", limit)
                .query((rs, n) -> order(rs))
                .list());
        return new Listed(page, total);
    }

    /** How many confirmed orders are at each step now. */
    public Map<Status, Integer> counts() {
        var counts = new java.util.EnumMap<Status, Integer>(Status.class);
        for (var s : Status.values()) {
            if (s.confirmed()) {
                counts.put(s, 0);
            }
        }
        jdbc.sql("select status, count(*) as n from orders where confirmed_at is not null group by status")
                .query(rs -> {
                    counts.put(status(rs.getString("status")), rs.getInt("n"));
                });
        return counts;
    }

    /** A seller's own things in one order, as they were when it was placed: what to have ready for it. */
    public record SellerLine(String sku, String name, String colour, String size, int quantity, BigDecimal price) {}

    /**
     * A confirmed order that holds things of a seller, with those things only: nothing of who placed it, nor of the
     * other things in it.
     */
    public record SellerOrder(long number, Status status, Instant confirmedAt, LocalDate arrivesOn,
            List<SellerLine> lines) {

        /** As a shopper reads it out: 123-456-789. */
        public String shown() {
            return Orders.shown(number);
        }
    }

    /** One page of a seller's orders, and how many there are in all. */
    public record SellerOrders(List<SellerOrder> orders, int total) {}

    /** One page of the confirmed orders that hold things of this seller, newest first. */
    public SellerOrders ofSeller(long seller, int offset, int limit) {
        var where = """
                from orders o
                where o.confirmed_at is not null
                  and exists (select 1 from order_item i
                              join product_variant v on v.id = i.variant_id
                              join product p on p.id = v.product_id
                              where i.order_id = o.id and p.seller_id = :seller)
                """;
        int total = jdbc.sql("select count(*) " + where).param("seller", seller).query(Integer.class).single();
        record Found(long id, long number, Status status, Instant confirmedAt, LocalDate arrivesOn) {}
        var found = jdbc.sql("select o.id, o.number, o.status, o.confirmed_at, o.arrives_on " + where
                        + " order by o.confirmed_at desc, o.id desc offset :offset limit :limit")
                .param("seller", seller).param("offset", offset).param("limit", limit)
                .query((rs, n) -> new Found(rs.getLong("id"), rs.getLong("number"), status(rs.getString("status")),
                        rs.getTimestamp("confirmed_at").toInstant(), rs.getObject("arrives_on", LocalDate.class)))
                .list();
        if (found.isEmpty()) {
            return new SellerOrders(List.of(), total);
        }
        var lines = new HashMap<Long, List<SellerLine>>();
        jdbc.sql("""
                select i.order_id, i.sku, i.name, i.colour, i.size, i.quantity, i.price
                from order_item i
                join product_variant v on v.id = i.variant_id
                join product p on p.id = v.product_id
                where i.order_id in (:ids) and p.seller_id = :seller
                order by i.order_id, i.position
                """)
                .param("ids", found.stream().map(Found::id).toList()).param("seller", seller)
                .query(rs -> {
                    lines.computeIfAbsent(rs.getLong("order_id"), k -> new ArrayList<>())
                            .add(new SellerLine(rs.getString("sku"), rs.getString("name"), rs.getString("colour"),
                                    rs.getString("size"), rs.getInt("quantity"), rs.getBigDecimal("price")));
                });
        var orders = found.stream().map(f -> new SellerOrder(f.number(), f.status(), f.confirmedAt(), f.arrivesOn(),
                List.copyOf(lines.getOrDefault(f.id(), List.of())))).toList();
        return new SellerOrders(orders, total);
    }

    /** Orders that waited longer than 15 minutes lapse, and what they held can be bought again. Says how many. */
    @Transactional
    public int lapse() {
        var due = jdbc.sql("""
                select id, status, hold, false as open from orders
                where status = 'waiting' and until <= now()
                order by id
                limit :most
                for update skip locked
                """)
                .param("most", LAPSE_AT_ONCE)
                .query((rs, n) -> head(rs))
                .list();
        due.forEach(this::end);
        return due.size();
    }

    /**
     * Orders that were never confirmed go 30 days after they were placed, as the privacy page says: nothing was sold,
     * so the law asks to keep nothing of them. Says how many went.
     */
    @Transactional
    public int tidy() {
        return jdbc.sql("""
                delete from orders o
                where status = 'lapsed' and confirmed_at is null and placed_at < now() - interval '30 days'
                  and not exists (select 1 from invoice where order_id = o.id)
                  and not exists (select 1 from refund where order_id = o.id)
                  and not exists (select 1 from pay_in where order_id = o.id)
                  and not exists (select 1 from cash_collection where order_id = o.id)
                  and not exists (select 1 from cash_closing where order_id = o.id)
                  and not exists (select 1 from complaint where order_id = o.id)
                """)
                .update();
    }

    /** As a shopper reads it out: 123-456-789. */
    public static String shown(long number) {
        var digits = Long.toString(number);
        return digits.substring(0, 3) + "-" + digits.substring(3, 6) + "-" + digits.substring(6);
    }

    /** A number as a shopper may type it, with or without the dashes; empty when it cannot be one. */
    public static Optional<Long> number(String typed) {
        var digits = typed.replace("-", "").replace(" ", "");
        return digits.matches("[1-9][0-9]{8}") ? Optional.of(Long.parseLong(digits)) : Optional.empty();
    }

    /** One at a time for the key, to the end of the transaction. */
    private void lock(String key) {
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", key)
                .query((rs, n) -> n)
                .single();
    }

    private void end(Head head) {
        holds.release(head.hold());
        jdbc.sql("update orders set status = 'lapsed', asker = null, wide = null where id = :id")
                .param("id", head.id()).update();
        voided(head.id());
        history(head.id(), "lapsed");
    }

    /** Nothing is to be paid for the order any more. Money paid online stays paid: what goes back is in refund. */
    private void voided(long order) {
        jdbc.sql("update payment set status = 'void', changed_at = now() where order_id = :id and status <> 'paid'")
                .param("id", order).update();
    }

    /** How the order is paid, whether its money came online, and whether its number was checked. */
    private Money money(long order) {
        return jdbc.sql("""
                select coalesce(p.method, 'cash') as method, coalesce(p.status = 'paid', false) as paid,
                       o.checked_at is not null as checked
                from orders o left join payment p on p.order_id = o.id
                where o.id = :id
                """)
                .param("id", order)
                .query((rs, n) -> new Money(pay(rs.getString("method")), rs.getBoolean("paid"),
                        rs.getBoolean("checked")))
                .single();
    }

    /**
     * Whether money that came late may still confirm this lapsed order: it lapsed less than an hour ago, its shopper
     * did not delete their account since, and placed no order since, from the same cart or for the same number. A new
     * order for the same number waits meanwhile, so that it is seen.
     */
    private boolean revivable(long order) {
        var phone = jdbc.sql("select phone from orders where id = :id").param("id", order).query(String.class).single();
        lock("orders-phone:" + phone);
        return jdbc.sql("""
                select exists (
                  select 1 from orders o
                  where o.id = :id and o.hidden_at is null and o.until > now() - make_interval(mins => :minutes)
                    and not exists (select 1 from orders n where n.id > o.id and (n.owner = o.owner or n.phone = o.phone))
                )
                """)
                .param("id", order)
                .param("minutes", (int) REVIVES.toMinutes())
                .query(Boolean.class)
                .single();
    }

    /** The order with this number, locked to the end of the transaction, so that two steps never cross. */
    private Head locked(long number) {
        return jdbc.sql("""
                select id, status, hold, status = 'waiting' and until > now() as open
                from orders where number = :n
                for update
                """)
                .param("n", number)
                .query((rs, n) -> head(rs))
                .optional()
                .orElseThrow(() -> new NotFound("There is no order " + shown(number) + "."));
    }

    private Moved unmoved(long number) {
        return new Moved(withNumber(number).orElseThrow(), false);
    }

    /** Refused unless the order is at one of the steps "to" comes after. */
    private static void allowed(Head head, Status to, Status... from) {
        for (var f : from) {
            if (head.status() == f) {
                return;
            }
        }
        var now = head.status();
        throw new Refused("step", switch (now) {
            case WAITING, LAPSED -> "This order is not confirmed.";
            case CANCELLED -> "This order was cancelled.";
            case DELIVERED -> "This order was delivered already.";
            case RETURNING -> "This order was not delivered: it is on its way back to the shop.";
            case BACK -> "This order was not delivered, and is back in the shop.";
            case SHIPPED, OUT -> to == Status.CANCELLED
                    ? "This order is with the courier now, so it cannot be cancelled."
                    : to == Status.BACK ? "Please say first that it was not delivered."
                    : "This order has left the shop already.";
            case CONFIRMED, PACKED -> to == Status.SHIPPED ? "Please pack it first." : "It is not with the courier yet.";
        });
    }

    private void move(Head head, Status to) {
        jdbc.sql("update orders set status = :status where id = :id")
                .param("status", to.kept()).param("id", head.id()).update();
        history(head.id(), to.kept());
    }

    private void history(long order, String status) {
        jdbc.sql("insert into order_status_history (order_id, status) values (:order, :status)")
                .param("order", order).param("status", status).update();
    }

    /** Nine digits that no order has yet, the first of them not 0. Hard to guess, so they say nothing about sales. */
    private long freshNumber() {
        while (true) {
            long number = 100_000_000L + random.nextInt(900_000_000);
            boolean taken = jdbc.sql("select exists (select 1 from orders where number = :n)").param("n", number)
                    .query(Boolean.class).single();
            if (!taken) {
                return number;
            }
        }
    }

    /** The things, the steps and the parcels of these orders, each read in one go; and why those that came back did. */
    private List<Order> complete(List<Order> heads) {
        if (heads.isEmpty()) {
            return heads;
        }
        var ids = heads.stream().map(Order::id).toList();
        var lines = new HashMap<Long, List<Line>>();
        jdbc.sql("""
                select order_id, variant_id, slug, name, colour, size, sku, quantity, price, return_days, discount
                from order_item
                where order_id in (:ids)
                order by order_id, position
                """)
                .param("ids", ids)
                .query(rs -> {
                    lines.computeIfAbsent(rs.getLong("order_id"), id -> new ArrayList<>()).add(line(rs));
                });
        var steps = new HashMap<Long, List<Step>>();
        jdbc.sql("select order_id, status, at from order_status_history where order_id in (:ids) order by order_id, at, id")
                .param("ids", ids)
                .query(rs -> {
                    var kept = rs.getString("status");
                    steps.computeIfAbsent(rs.getLong("order_id"), id -> new ArrayList<>()).add(new Step(
                            "placed".equals(kept) ? Status.WAITING : status(kept), rs.getTimestamp("at").toInstant()));
                });
        var parcels = new HashMap<Long, Shipment>();
        jdbc.sql("select order_id, courier, tracking, link, handed_at from shipment where order_id in (:ids)")
                .param("ids", ids)
                .query(rs -> {
                    parcels.put(rs.getLong("order_id"), new Shipment(rs.getString("courier"), rs.getString("tracking"),
                            rs.getString("link"), rs.getTimestamp("handed_at").toInstant()));
                });
        var pays = new HashMap<Long, Pay>();
        var paid = new HashSet<Long>();
        jdbc.sql("select order_id, method, status from payment where order_id in (:ids)")
                .param("ids", ids)
                .query(rs -> {
                    long id = rs.getLong("order_id");
                    pays.put(id, pay(rs.getString("method")));
                    if ("paid".equals(rs.getString("status"))) {
                        paid.add(id);
                    }
                });
        var back = cameBack(heads.stream().filter(o -> o.status().undelivered()).map(Order::id).toList());
        return heads.stream().map(o -> o.with(List.copyOf(lines.getOrDefault(o.id(), List.of())),
                List.copyOf(steps.getOrDefault(o.id(), List.of())), parcels.get(o.id()), back.get(o.id()),
                pays.getOrDefault(o.id(), Pay.CASH), paid.contains(o.id()))).toList();
    }

    /** Why the parcels of these orders were not delivered, and how their things were when they were back. */
    private Map<Long, CameBack> cameBack(List<Long> ids) {
        var found = new HashMap<Long, CameBack>();
        if (ids.isEmpty()) {
            return found;
        }
        var fine = new HashMap<Long, List<Integer>>();
        jdbc.sql("select order_id, fine from parcel_back_item where order_id in (:ids) order by order_id, position")
                .param("ids", ids)
                .query(rs -> {
                    fine.computeIfAbsent(rs.getLong("order_id"), id -> new ArrayList<>()).add(rs.getInt("fine"));
                });
        jdbc.sql("select order_id, reason, words, said_at, checked_at, damage from parcel_back where order_id in (:ids)")
                .param("ids", ids)
                .query(rs -> {
                    long id = rs.getLong("order_id");
                    var checked = rs.getTimestamp("checked_at");
                    found.put(id, new CameBack(Undelivered.valueOf(rs.getString("reason").toUpperCase(Locale.ROOT)),
                            rs.getString("words"), rs.getTimestamp("said_at").toInstant(),
                            checked == null ? null : checked.toInstant(), List.copyOf(fine.getOrDefault(id, List.of())),
                            rs.getString("damage")));
                });
        return found;
    }

    private static Line line(ResultSet rs) throws SQLException {
        return new Line(rs.getLong("variant_id"), rs.getString("slug"), rs.getString("name"), rs.getString("colour"),
                rs.getString("size"), rs.getString("sku"), rs.getInt("quantity"), rs.getBigDecimal("price"),
                rs.getInt("return_days"), rs.getBigDecimal("discount"));
    }

    private static Head head(ResultSet rs) throws SQLException {
        return new Head(rs.getLong("id"), status(rs.getString("status")), rs.getObject("hold", UUID.class),
                rs.getBoolean("open"));
    }

    private static Status status(String kept) {
        return Status.valueOf(kept.toUpperCase(Locale.ROOT));
    }

    private static Pay pay(String kept) {
        return Pay.valueOf(kept.toUpperCase(Locale.ROOT));
    }

    /** An order without its things, steps, parcel and payment yet: see complete. */
    private static Order order(ResultSet rs) throws SQLException {
        long id = rs.getLong("customer_id");
        @Nullable Long customer = rs.wasNull() ? null : id;
        var confirmed = rs.getTimestamp("confirmed_at");
        var by = rs.getString("cancelled_by");
        return new Order(rs.getLong("id"), rs.getLong("number"), rs.getObject("owner", UUID.class), customer,
                rs.getString("phone"),
                new Address(rs.getString("name"), rs.getString("house"), rs.getString("area"), rs.getString("city"),
                        rs.getString("state"), rs.getString("pin")),
                List.of(), rs.getBigDecimal("items"), rs.getBigDecimal("delivery"), rs.getBigDecimal("total"),
                rs.getObject("arrives_on", LocalDate.class), status(rs.getString("status")), rs.getBoolean("open"),
                rs.getTimestamp("until").toInstant(), rs.getTimestamp("placed_at").toInstant(),
                confirmed == null ? null : confirmed.toInstant(), List.of(), null,
                by == null ? null : new Cancelled(By.valueOf(by.toUpperCase(Locale.ROOT)), rs.getString("cancel_reason")),
                null, Pay.CASH, false, rs.getTimestamp("checked_at") != null, rs.getString("coupon"),
                rs.getBigDecimal("discount"));
    }
}

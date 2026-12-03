package app.shop.orders;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import app.shop.platform.Refused;
import app.shop.stock.Holds;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The orders. Placing one holds its things at once; confirming it sells them; one that waits longer than 15 minutes
 * lapses and gives them back. The same key twice is one order, and one cart places one order at a time.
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

    public enum Status {
        /** Placed, its things held, waiting for the code from the text. */
        WAITING,
        /** The code was right, or the shopper was signed in: the things are sold and the cash is due at the door. */
        CONFIRMED,
        /** Not confirmed in time, or placed again: what it held can be bought again. */
        LAPSED;

        String kept() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Where an order goes, and who takes it. "area" is the street, area or landmark, and may be empty. */
    public record Address(String name, String house, String area, String city, String state, String pin) {}

    /** One thing of an order, as it was bought; "price" is each. */
    public record Line(long variant, String slug, String name, String colour, String size, String sku, int quantity,
            BigDecimal price) {}

    /**
     * An order to place: the key "Place order" was sent with, the cart it comes from, the account when the shopper is
     * signed in, the phone as +91 and ten digits, and the money: "items" and "delivery" add up to what is paid.
     */
    public record NewOrder(UUID key, UUID owner, @Nullable Long customer, String phone, Address address,
            List<Line> lines, BigDecimal items, BigDecimal delivery, LocalDate arrivesOn) {}

    /** An order. "open" says that it waits and its 15 minutes are not over. */
    public record Order(long id, long number, UUID owner, @Nullable Long customer, String phone, Address address,
            List<Line> lines, BigDecimal items, BigDecimal delivery, BigDecimal total, LocalDate arrivesOn,
            Status status, boolean open, Instant until, Instant placedAt, @Nullable Instant confirmedAt) {

        /** As a shopper reads it out: 123-456-789. */
        public String shown() {
            return Orders.shown(number);
        }

        private Order with(List<Line> things) {
            return new Order(id, number, owner, customer, phone, address, things, items, delivery, total, arrivesOn,
                    status, open, until, placedAt, confirmedAt);
        }
    }

    private record Head(long id, Status status, UUID hold, boolean open) {}

    private final JdbcClient jdbc;
    private final Holds holds;
    private final SecureRandom random = new SecureRandom();

    Orders(JdbcClient jdbc, Holds holds) {
        this.jdbc = jdbc;
        this.holds = holds;
    }

    /** One order at a time for one cart: a second tap waits for the first, and then finds its order by the key. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(UUID owner) {
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", "orders:" + owner)
                .query((rs, n) -> n)
                .single();
    }

    public Optional<Order> withKey(UUID owner, UUID key) {
        return jdbc.sql("select number from orders where owner = :o and key = :k")
                .param("o", owner).param("k", key).query(Long.class).optional().flatMap(this::withNumber);
    }

    public Optional<Order> withNumber(long number) {
        var lines = jdbc.sql("""
                select i.variant_id, i.slug, i.name, i.colour, i.size, i.sku, i.quantity, i.price
                from order_item i join orders o on o.id = i.order_id
                where o.number = :n
                order by i.position
                """)
                .param("n", number)
                .query((rs, n) -> line(rs))
                .list();
        return jdbc.sql("""
                select *, status = 'waiting' and until > now() as open from orders where number = :n
                """)
                .param("n", number)
                .query((rs, n) -> order(rs, lines))
                .optional();
    }

    /**
     * The orders of an account, newest first, from every browser it signed in on and those its number confirmed as a
     * guest. Only confirmed ones: one that waits for its code is not an order yet.
     */
    public List<Order> ofCustomer(long customer) {
        return withLines(jdbc.sql("""
                select *, false as open from orders
                where customer_id = :c and confirmed_at is not null
                order by placed_at desc, id desc
                limit :most
                """)
                .param("c", customer)
                .param("most", LISTED)
                .query((rs, n) -> order(rs, List.of()))
                .list());
    }

    /** The confirmed orders placed from one cart, such as a guest's, newest first. */
    public List<Order> ofCart(UUID owner) {
        return withLines(jdbc.sql("""
                select *, false as open from orders
                where owner = :o and confirmed_at is not null
                order by placed_at desc, id desc
                limit :most
                """)
                .param("o", owner)
                .param("most", LISTED)
                .query((rs, n) -> order(rs, List.of()))
                .list());
    }

    /**
     * The orders a phone confirmed as a guest join the account of that phone, so that they are there wherever it
     * signs in. An order placed while signed in stays with its account, even when it went to another number, such as
     * a gift. Says how many joined.
     */
    @Transactional
    public int join(String phone, long customer) {
        return jdbc.sql("""
                update orders set customer_id = :c
                where phone = :p and customer_id is null and confirmed_at is not null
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

    /** Places an order and holds its things; it waits for its code. Throws Holds.Short when one has too few left. */
    @Transactional
    public Order place(NewOrder o) {
        if (o.lines().isEmpty()) {
            throw new IllegalArgumentException("An order without things");
        }
        long number = freshNumber();
        var address = o.address();
        var placed = jdbc.sql("""
                insert into orders (number, key, owner, customer_id, phone, name, house, area, city, state, pin, items,
                                    delivery, total, arrives_on, until)
                values (:number, :key, :owner, :customer, :phone, :name, :house, :area, :city, :state, :pin, :items,
                        :delivery, :total, :arrives, now() + make_interval(mins => :minutes))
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
                .param("total", o.items().add(o.delivery()))
                .param("arrives", o.arrivesOn())
                .param("minutes", (int) HELD.toMinutes())
                .query((rs, n) -> new Head(rs.getLong("id"), Status.WAITING, rs.getObject("hold", UUID.class), true))
                .single();
        var wanted = new HashMap<Long, Integer>();
        int position = 0;
        for (var line : o.lines()) {
            jdbc.sql("""
                    insert into order_item (order_id, position, variant_id, slug, name, colour, size, sku, quantity,
                                            price)
                    values (:order, :position, :variant, :slug, :name, :colour, :size, :sku, :quantity, :price)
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
                    .update();
            wanted.merge(line.variant(), line.quantity(), Integer::sum);
        }
        jdbc.sql("insert into payment (order_id, amount) values (:order, :amount)")
                .param("order", placed.id()).param("amount", o.items().add(o.delivery())).update();
        history(placed.id(), "placed");
        holds.hold(placed.hold(), wanted);
        return withNumber(number).orElseThrow();
    }

    /**
     * Confirms an order that waits: its things are sold, and the cash is due at the door. Asked again, it stays
     * confirmed. Refused once its 15 minutes are over.
     */
    @Transactional
    public Order confirm(long number) {
        var head = jdbc.sql("""
                select id, status, hold, status = 'waiting' and until > now() as open
                from orders where number = :n
                for update
                """)
                .param("n", number)
                .query((rs, n) -> head(rs))
                .optional()
                .orElseThrow(() -> new IllegalArgumentException("No order " + number));
        if (head.status() == Status.CONFIRMED) {
            return withNumber(number).orElseThrow();
        }
        if (!head.open()) {
            throw new Refused("code", LATE);
        }
        if (!holds.sell(head.hold())) {
            throw new IllegalStateException("Order " + number + " waits, but holds nothing");
        }
        jdbc.sql("update orders set status = 'confirmed', confirmed_at = now() where id = :id")
                .param("id", head.id()).update();
        jdbc.sql("update payment set status = 'due', changed_at = now() where order_id = :id")
                .param("id", head.id()).update();
        history(head.id(), "confirmed");
        return withNumber(number).orElseThrow();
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

    private void end(Head head) {
        holds.release(head.hold());
        jdbc.sql("update orders set status = 'lapsed' where id = :id").param("id", head.id()).update();
        jdbc.sql("update payment set status = 'void', changed_at = now() where order_id = :id")
                .param("id", head.id()).update();
        history(head.id(), "lapsed");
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

    /** The things of these orders, in one go. */
    private List<Order> withLines(List<Order> heads) {
        if (heads.isEmpty()) {
            return heads;
        }
        var lines = new HashMap<Long, List<Line>>();
        jdbc.sql("""
                select order_id, variant_id, slug, name, colour, size, sku, quantity, price from order_item
                where order_id in (:ids)
                order by order_id, position
                """)
                .param("ids", heads.stream().map(Order::id).toList())
                .query(rs -> {
                    lines.computeIfAbsent(rs.getLong("order_id"), id -> new ArrayList<>()).add(line(rs));
                });
        return heads.stream().map(o -> o.with(List.copyOf(lines.getOrDefault(o.id(), List.of())))).toList();
    }

    private static Line line(ResultSet rs) throws SQLException {
        return new Line(rs.getLong("variant_id"), rs.getString("slug"), rs.getString("name"), rs.getString("colour"),
                rs.getString("size"), rs.getString("sku"), rs.getInt("quantity"), rs.getBigDecimal("price"));
    }

    private static Head head(ResultSet rs) throws SQLException {
        return new Head(rs.getLong("id"), status(rs.getString("status")), rs.getObject("hold", UUID.class),
                rs.getBoolean("open"));
    }

    private static Status status(String kept) {
        return Status.valueOf(kept.toUpperCase(Locale.ROOT));
    }

    private static Order order(ResultSet rs, List<Line> lines) throws SQLException {
        long id = rs.getLong("customer_id");
        @Nullable Long customer = rs.wasNull() ? null : id;
        var confirmed = rs.getTimestamp("confirmed_at");
        return new Order(rs.getLong("id"), rs.getLong("number"), rs.getObject("owner", UUID.class), customer,
                rs.getString("phone"),
                new Address(rs.getString("name"), rs.getString("house"), rs.getString("area"), rs.getString("city"),
                        rs.getString("state"), rs.getString("pin")),
                lines, rs.getBigDecimal("items"), rs.getBigDecimal("delivery"), rs.getBigDecimal("total"),
                rs.getObject("arrives_on", LocalDate.class), status(rs.getString("status")), rs.getBoolean("open"),
                rs.getTimestamp("until").toInstant(), rs.getTimestamp("placed_at").toInstant(),
                confirmed == null ? null : confirmed.toInstant());
    }
}

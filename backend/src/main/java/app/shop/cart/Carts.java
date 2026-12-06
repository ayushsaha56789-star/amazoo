package app.shop.cart;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import app.shop.catalogue.Catalogue;
import app.shop.catalogue.Product;
import app.shop.platform.Refused;
import app.shop.price.Prices;
import app.shop.settings.Settings;
import app.shop.stock.Stock;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The carts. A change sets the number of one thing ("2 mugs") instead of adding one, so a change that is sent again
 * does no harm; its key makes sure it counts once all the same.
 */
@Service
public class Carts {

    /** How many different things one cart holds. */
    public static final int MOST_LINES = 50;

    /** One thing in the cart: the variant, how many, and its price when it was put in. */
    public record Line(long variant, int quantity, BigDecimal price, Instant added) {}

    /**
     * The things in a cart, newest first, and the code of the coupon its shopper typed, if any. The version grows with
     * every change.
     */
    public record Cart(int version, List<Line> lines, @Nullable String coupon) {}

    private final JdbcClient jdbc;
    private final Catalogue catalogue;
    private final Prices prices;
    private final Stock stock;
    private final Settings settings;

    Carts(JdbcClient jdbc, Catalogue catalogue, Prices prices, Stock stock, Settings settings) {
        this.jdbc = jdbc;
        this.catalogue = catalogue;
        this.prices = prices;
        this.stock = stock;
        this.settings = settings;
    }

    /** Whether the owner has a cart, empty or not. */
    public boolean has(UUID owner) {
        return jdbc.sql("select exists (select 1 from cart where owner = :o)")
                .param("o", owner)
                .query(Boolean.class)
                .single();
    }

    /**
     * Forgets the carts of guests that nobody changed for 30 days, as the privacy page says, and the keys of changes
     * after a day. The cart of an account stays: its owner is the owner of the customer (see the customer module).
     */
    @Transactional
    public int tidy() {
        jdbc.sql("delete from cart_change where at < now() - interval '1 day'").update();
        return jdbc.sql("""
                delete from cart c
                where changed_at < now() - interval '30 days'
                  and not exists (select 1 from customer where owner = c.owner)
                """)
                .update();
    }

    /** Forgets a cart with its lines, such as that of an account its shopper deletes. */
    public void forget(UUID owner) {
        jdbc.sql("delete from cart where owner = :o").param("o", owner).update();
    }

    public Cart of(UUID owner) {
        var head = jdbc.sql("select version, coupon from cart where owner = :o").param("o", owner)
                .query((rs, n) -> new Cart(rs.getInt("version"), List.of(), rs.getString("coupon")))
                .optional().orElse(new Cart(0, List.of(), null));
        var lines = jdbc.sql("""
                select variant_id, quantity, price, added_at from cart_line
                where owner = :o and quantity > 0
                order by added_at desc, variant_id
                """)
                .param("o", owner)
                .query((rs, n) -> new Line(rs.getLong("variant_id"), rs.getInt("quantity"), rs.getBigDecimal("price"),
                        rs.getTimestamp("added_at").toInstant()))
                .list();
        return new Cart(head.version(), lines, head.coupon());
    }

    /**
     * Puts a coupon into the cart, in the place of the one it had, or takes it out with none: a cart has one coupon.
     * The code is one that is there: see Coupons.usable.
     */
    @Transactional
    public Cart coupon(UUID owner, @Nullable String code) {
        if (code != null) {
            jdbc.sql("insert into cart (owner) values (:o) on conflict do nothing").param("o", owner).update();
        }
        jdbc.sql("update cart set coupon = :c, version = version + 1, changed_at = now() where owner = :o")
                .param("c", code).param("o", owner).update();
        return of(owner);
    }

    /**
     * Sets how many of one thing are in the cart; 0 takes it out. More is only taken while the thing is on sale and in
     * stock; less is always taken. A thing taken out and put back within ten minutes comes back as it was, with the
     * price and the place it had: that is what Undo does.
     */
    @Transactional
    public Cart set(UUID owner, long variant, int quantity, UUID key) {
        jdbc.sql("insert into cart (owner) values (:o) on conflict do nothing").param("o", owner).update();
        // the changes of one cart are made one after the other
        jdbc.sql("select version from cart where owner = :o for update").param("o", owner).query(Integer.class).single();
        boolean fresh = jdbc.sql("insert into cart_change (owner, key) values (:o, :k) on conflict do nothing")
                .param("o", owner).param("k", key).update() == 1;
        if (fresh) {
            // taken out more than ten minutes ago: too late for Undo, so it is put in again as a new thing
            jdbc.sql("delete from cart_line where owner = :o and quantity = 0 and changed_at < now() - interval '10 minutes'")
                    .param("o", owner).update();
            change(owner, variant, quantity);
            jdbc.sql("update cart set version = version + 1, changed_at = now() where owner = :o").param("o", owner)
                    .update();
            jdbc.sql("delete from cart_change where owner = :o and at < now() - interval '1 day'").param("o", owner)
                    .update();
        }
        return of(owner);
    }

    /**
     * A guest signed in: the things in the guest's cart join the cart of the account, and the guest's cart is gone.
     * Nothing is lost and nothing counts twice: a thing in both carts is there once, as many as the larger of the two,
     * with the price and the place of the one put in first. Nothing is taken away for a limit either. A coupon of the
     * guest's cart takes the place of the account's: it was typed last. Says how many things the guest had.
     */
    @Transactional
    public int join(UUID from, UUID to) {
        if (from.equals(to)) {
            return 0;
        }
        jdbc.sql("insert into cart (owner) values (:o) on conflict do nothing").param("o", to).update();
        // both carts wait for the changes before; always in the same order, so two joins never wait for each other
        jdbc.sql("select owner from cart where owner in (:a, :b) order by owner for update")
                .param("a", from).param("b", to).query(UUID.class).list();
        int lines = lines(from);
        jdbc.sql("""
                insert into cart_line as l (owner, variant_id, quantity, price, added_at)
                select :t, variant_id, quantity, price, added_at from cart_line where owner = :f and quantity > 0
                on conflict (owner, variant_id) do update set
                  quantity   = greatest(l.quantity, excluded.quantity),
                  price      = case when l.quantity = 0 or excluded.added_at < l.added_at then excluded.price else l.price end,
                  added_at   = case when l.quantity = 0 or excluded.added_at < l.added_at then excluded.added_at else l.added_at end,
                  changed_at = now()
                """)
                .param("t", to).param("f", from).update();
        // a change the browser sends again after signing in still counts once
        jdbc.sql("""
                insert into cart_change (owner, key, at) select :t, key, at from cart_change where owner = :f
                on conflict do nothing
                """)
                .param("t", to).param("f", from).update();
        jdbc.sql("""
                update cart set version = version + 1, changed_at = now(),
                  coupon = coalesce((select f.coupon from cart f where f.owner = :f), coupon)
                where owner = :o
                """)
                .param("o", to).param("f", from).update();
        jdbc.sql("delete from cart where owner = :o").param("o", from).update();
        return lines;
    }

    /**
     * Things that were bought leave the cart: as many as were bought, and the rest of a thing stays. The coupon the
     * order used leaves it too, if the cart still has it. The key makes sure that one order takes its things out once,
     * even when it is confirmed again.
     */
    @Transactional
    public Cart bought(UUID owner, UUID key, Map<Long, Integer> quantities, @Nullable String coupon) {
        var cart = jdbc.sql("select version from cart where owner = :o for update").param("o", owner)
                .query(Integer.class).optional();
        if (cart.isEmpty() || quantities.isEmpty()) {
            return of(owner);
        }
        boolean fresh = jdbc.sql("insert into cart_change (owner, key) values (:o, :k) on conflict do nothing")
                .param("o", owner).param("k", key).update() == 1;
        if (fresh) {
            for (var bought : new TreeMap<>(quantities).entrySet()) {
                jdbc.sql("""
                        update cart_line set quantity = greatest(quantity - :n, 0), changed_at = now()
                        where owner = :o and variant_id = :v
                        """)
                        .param("n", bought.getValue()).param("o", owner).param("v", bought.getKey()).update();
            }
            // bought, not taken out: Undo does not bring it back
            jdbc.sql("delete from cart_line where owner = :o and quantity = 0 and variant_id in (:v)")
                    .param("o", owner).param("v", List.copyOf(quantities.keySet())).update();
            jdbc.sql("""
                    update cart set version = version + 1, changed_at = now(),
                      coupon = case when coupon = cast(:c as text) then null else coupon end
                    where owner = :o
                    """)
                    .param("c", coupon).param("o", owner).update();
        }
        return of(owner);
    }

    private void change(UUID owner, long variant, int quantity) {
        int most = settings.mostOfOne();
        if (quantity < 0 || quantity > most) {
            throw new Refused("quantity", most + " is the most of one thing in one order.");
        }
        int had = jdbc.sql("select quantity from cart_line where owner = :o and variant_id = :v")
                .param("o", owner).param("v", variant).query(Integer.class).optional().orElse(0);
        if (quantity <= had) {
            jdbc.sql("update cart_line set quantity = :q, changed_at = now() where owner = :o and variant_id = :v")
                    .param("q", quantity).param("o", owner).param("v", variant).update();
            return;
        }
        var price = prices.now(List.of(variant)).get(variant);
        if (price == null || !onSale(variant)) {
            throw new Refused("variant", "This is not sold any more.");
        }
        int left = stock.left(List.of(variant)).getOrDefault(variant, 0);
        if (quantity > left) {
            throw new Refused("quantity", left == 0 ? "This is sold out." : "Only " + left + " left.");
        }
        if (had == 0 && lines(owner) >= MOST_LINES) {
            throw new Refused("variant", "A cart holds up to " + MOST_LINES + " different things.");
        }
        jdbc.sql("""
                insert into cart_line (owner, variant_id, quantity, price) values (:o, :v, :q, :p)
                on conflict (owner, variant_id) do update set quantity = excluded.quantity, changed_at = now()
                """)
                .param("o", owner).param("v", variant).param("q", quantity).param("p", price).update();
    }

    private int lines(UUID owner) {
        return jdbc.sql("select count(*) from cart_line where owner = :o and quantity > 0").param("o", owner)
                .query(Integer.class).single();
    }

    private boolean onSale(long variant) {
        return catalogue.products(List.copyOf(catalogue.productsOf(List.of(variant)))).stream()
                .filter(p -> p.state() == Product.State.LIVE)
                .anyMatch(p -> p.activeVariants().stream().anyMatch(v -> v.id() == variant));
    }
}

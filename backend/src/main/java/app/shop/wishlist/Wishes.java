package app.shop.wishlist;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import app.shop.cart.Carts;
import app.shop.catalogue.Catalogue;
import app.shop.catalogue.Product;
import app.shop.platform.Refused;
import app.shop.price.Prices;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The wishlists. A change says whether one product in one colour is saved or not, so a change that is sent again does
 * no harm; its key makes sure it counts once all the same. A move between the wishlist and the cart changes both in
 * one step: a thing is never in both, and never in neither.
 */
@Service
public class Wishes {

    /** How many things one wishlist holds. */
    public static final int MOST = 200;

    /**
     * One saved thing: a product in one colour, its size if one was chosen and "" if not, and its price when it was
     * saved. Without a size, that is the lowest price of the colour.
     */
    public record Wish(long product, String colour, String size, BigDecimal price, Instant saved) {}

    /** The things in a wishlist, newest first. The version grows with every change. */
    public record Wishlist(int version, List<Wish> wishes) {}

    private final JdbcClient jdbc;
    private final Catalogue catalogue;
    private final Prices prices;
    private final Carts carts;

    Wishes(JdbcClient jdbc, Catalogue catalogue, Prices prices, Carts carts) {
        this.jdbc = jdbc;
        this.catalogue = catalogue;
        this.prices = prices;
        this.carts = carts;
    }

    /** Whether the owner has a wishlist, empty or not. */
    public boolean has(UUID owner) {
        return jdbc.sql("select exists (select 1 from wishlist where owner = :o)")
                .param("o", owner)
                .query(Boolean.class)
                .single();
    }

    /**
     * Forgets the wishlists of guests that nobody changed for 30 days, as the privacy page says, and the keys of
     * changes after a day. The wishlist of an account stays: its owner is the owner of the customer (see the customer
     * module).
     */
    @Transactional
    public int tidy() {
        jdbc.sql("delete from wishlist_change where at < now() - interval '1 day'").update();
        return jdbc.sql("""
                delete from wishlist w
                where changed_at < now() - interval '30 days'
                  and not exists (select 1 from customer where owner = w.owner)
                """)
                .update();
    }

    /** Forgets a wishlist with what is on it, such as that of an account its shopper deletes. */
    public void forget(UUID owner) {
        jdbc.sql("delete from wishlist where owner = :o").param("o", owner).update();
    }

    public Wishlist of(UUID owner) {
        int version = jdbc.sql("select version from wishlist where owner = :o").param("o", owner)
                .query(Integer.class).optional().orElse(0);
        var wishes = jdbc.sql("""
                select product_id, colour, size, price, saved_at from wish
                where owner = :o and removed_at is null
                order by saved_at desc, product_id, colour
                """)
                .param("o", owner)
                .query((rs, n) -> new Wish(rs.getLong("product_id"), rs.getString("colour"), rs.getString("size"),
                        rs.getBigDecimal("price"), rs.getTimestamp("saved_at").toInstant()))
                .list();
        return new Wishlist(version, wishes);
    }

    /**
     * Saves one product in one colour, with its size if one is given, or takes it out. Saved again within ten minutes of
     * being taken out, it comes back as it was, with its day and its price: that is what Undo does. Saving what is
     * saved changes nothing but the size.
     */
    @Transactional
    public Wishlist set(UUID owner, long product, String colour, String size, boolean saved, UUID key) {
        if (begin(owner, key)) {
            if (saved) {
                save(owner, product, colour, size);
            } else {
                drop(owner, product, colour);
            }
            end(owner);
        }
        return of(owner);
    }

    /**
     * Moves a saved thing into the cart: "quantity" more of it go in, and it leaves the wishlist. A thing that comes in
     * sizes needs its size first.
     */
    @Transactional
    public Wishlist toCart(UUID owner, long product, String colour, String size, int quantity, UUID key) {
        if (quantity < 1) {
            throw new Refused("quantity", "At least one goes into the cart.");
        }
        if (begin(owner, key)) {
            long variant = kind(live(product), colour, size).id();
            carts.set(owner, variant, inCart(owner, variant) + quantity, key);
            drop(owner, product, colour);
            end(owner);
        }
        return of(owner);
    }

    /** Moves "quantity" of a thing out of the cart and saves it, with its size: "Save for later". */
    @Transactional
    public Wishlist fromCart(UUID owner, long variant, int quantity, UUID key) {
        if (quantity < 1) {
            throw new Refused("quantity", "At least one is saved for later.");
        }
        if (begin(owner, key)) {
            var product = catalogue.productsOf(List.of(variant)).stream().findFirst().flatMap(catalogue::product)
                    .orElseThrow(() -> new Refused("variant", "This is not sold any more."));
            var kind = product.variants().stream().filter(v -> v.id() == variant).findFirst().orElseThrow();
            carts.set(owner, variant, Math.max(inCart(owner, variant) - quantity, 0), key);
            save(owner, product.id(), kind.colour(), kind.size());
            end(owner);
        }
        return of(owner);
    }

    /**
     * A guest signed in: the things the guest saved join the wishlist of the account, and the guest's wishlist is gone.
     * A thing saved in both is there once: the one with a size, or else the one saved first. Nothing is left out for
     * the limit. Says how many things the guest had saved.
     */
    @Transactional
    public int join(UUID from, UUID to) {
        if (from.equals(to)) {
            return 0;
        }
        jdbc.sql("insert into wishlist (owner) values (:o) on conflict do nothing").param("o", to).update();
        // both wishlists wait for the changes before; always in the same order, so two joins never wait for each other
        jdbc.sql("select owner from wishlist where owner in (:a, :b) order by owner for update")
                .param("a", from).param("b", to).query(UUID.class).list();
        int wishes = count(from);
        // where both have the thing, the account's gives way when it was taken out, when only the guest's has a size,
        // or when the guest saved it first
        jdbc.sql("""
                delete from wish a using wish g
                where a.owner = :t and g.owner = :f and g.removed_at is null
                  and a.product_id = g.product_id and a.colour = g.colour
                  and (a.removed_at is not null
                       or (a.size = '' and g.size <> '')
                       or ((a.size = '') = (g.size = '') and g.saved_at < a.saved_at))
                """)
                .param("t", to).param("f", from).update();
        jdbc.sql("""
                insert into wish (owner, product_id, colour, size, price, saved_at)
                select :t, product_id, colour, size, price, saved_at from wish where owner = :f and removed_at is null
                on conflict do nothing
                """)
                .param("t", to).param("f", from).update();
        // a change the browser sends again after signing in still counts once
        jdbc.sql("""
                insert into wishlist_change (owner, key, at) select :t, key, at from wishlist_change where owner = :f
                on conflict do nothing
                """)
                .param("t", to).param("f", from).update();
        end(to);
        jdbc.sql("delete from wishlist where owner = :o").param("o", from).update();
        return wishes;
    }

    /** Starts a change of one wishlist, after the change before it. False when this very change was made already. */
    private boolean begin(UUID owner, UUID key) {
        jdbc.sql("insert into wishlist (owner) values (:o) on conflict do nothing").param("o", owner).update();
        jdbc.sql("select version from wishlist where owner = :o for update").param("o", owner).query(Integer.class)
                .single();
        boolean fresh = jdbc.sql("insert into wishlist_change (owner, key) values (:o, :k) on conflict do nothing")
                .param("o", owner).param("k", key).update() == 1;
        if (fresh) {
            // taken out more than ten minutes ago: too late for Undo, so it is saved again as a new thing
            jdbc.sql("delete from wish where owner = :o and removed_at < now() - interval '10 minutes'")
                    .param("o", owner).update();
        }
        return fresh;
    }

    private void end(UUID owner) {
        jdbc.sql("update wishlist set version = version + 1, changed_at = now() where owner = :o").param("o", owner)
                .update();
        jdbc.sql("delete from wishlist_change where owner = :o and at < now() - interval '1 day'").param("o", owner)
                .update();
    }

    private void save(UUID owner, long product, String colour, String size) {
        var ofColour = ofColour(live(product), colour);
        if (!size.isEmpty() && ofColour.stream().noneMatch(v -> v.size().equals(size))) {
            throw new Refused("size", "Size " + size + " is not sold any more.");
        }
        var now = prices.now(ofColour.stream().map(Product.Variant::id).toList());
        var price = ofColour.stream().filter(v -> size.isEmpty() || v.size().equals(size)).map(v -> now.get(v.id()))
                .filter(Objects::nonNull).min(Comparator.naturalOrder())
                .orElseThrow(() -> new Refused("product", "This is not sold any more."));
        var saved = jdbc.sql("select removed_at is null from wish where owner = :o and product_id = :p and colour = :c")
                .param("o", owner).param("p", product).param("c", colour).query(Boolean.class).optional();
        if (!saved.orElse(false) && count(owner) >= MOST) {
            throw new Refused("product", "A wishlist holds up to " + MOST + " things.");
        }
        if (saved.isEmpty()) {
            jdbc.sql("insert into wish (owner, product_id, colour, size, price) values (:o, :p, :c, :s, :price)")
                    .param("o", owner).param("p", product).param("c", colour).param("s", size).param("price", price)
                    .update();
            return;
        }
        // a new size is compared with its own price from now on
        jdbc.sql("""
                update wish set removed_at = null,
                  price = case when :s <> '' and :s <> size then :price else price end,
                  size  = case when :s <> '' then :s else size end
                where owner = :o and product_id = :p and colour = :c
                """)
                .param("o", owner).param("p", product).param("c", colour).param("s", size).param("price", price)
                .update();
    }

    private void drop(UUID owner, long product, String colour) {
        jdbc.sql("""
                update wish set removed_at = now()
                where owner = :o and product_id = :p and colour = :c and removed_at is null
                """)
                .param("o", owner).param("p", product).param("c", colour).update();
    }

    private int count(UUID owner) {
        return jdbc.sql("select count(*) from wish where owner = :o and removed_at is null").param("o", owner)
                .query(Integer.class).single();
    }

    private int inCart(UUID owner, long variant) {
        return carts.of(owner).lines().stream().filter(l -> l.variant() == variant).mapToInt(Carts.Line::quantity)
                .sum();
    }

    private Product live(long product) {
        return catalogue.product(product).filter(p -> p.state() == Product.State.LIVE)
                .orElseThrow(() -> new Refused("product", "This is not sold any more."));
    }

    private static List<Product.Variant> ofColour(Product product, String colour) {
        var ofColour = product.activeVariants().stream().filter(v -> v.colour().equals(colour)).toList();
        if (ofColour.isEmpty()) {
            throw new Refused("colour", "This colour is not sold any more.");
        }
        return ofColour;
    }

    /** The kind that goes into the cart: of this colour, and of this size, or the only one of the colour. */
    private static Product.Variant kind(Product product, String colour, String size) {
        var ofColour = ofColour(product, colour);
        if (size.isEmpty()) {
            if (ofColour.size() > 1) {
                throw new Refused("size", "Choose a size first.");
            }
            return ofColour.getFirst();
        }
        return ofColour.stream().filter(v -> v.size().equals(size)).findFirst()
                .orElseThrow(() -> new Refused("size", "Size " + size + " is not sold any more."));
    }
}

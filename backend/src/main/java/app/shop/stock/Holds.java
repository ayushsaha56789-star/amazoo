package app.shop.stock;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import app.shop.platform.Refused;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What orders hold. A hold takes from what is left at once, all or nothing, so two shoppers never both get the last
 * one: the second is told straight away. A hold is sold when its order is confirmed, or released when the order
 * lapses or is cancelled before it leaves; a release gives the things back once, however often it is asked for. A hold
 * that lapsed can be taken again, all or nothing, such as when the money of an order paid online comes a moment late.
 */
@Service
public class Holds {

    /** Fewer of a variant are left than an order wants. */
    public static final class Short extends Refused {

        private final long variant;
        private final int left;

        Short(long variant, int left) {
            super("stock", left == 0 ? "This is sold out." : "Only " + left + " left.");
            this.variant = variant;
            this.left = left;
        }

        public long variant() {
            return variant;
        }

        public int left() {
            return left;
        }
    }

    private record Freed(long variant, int quantity) {}

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    Holds(JdbcClient jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    /** Holds how many of each variant are wanted, under one name ("ref"); throws Short when one has too few left. */
    @Transactional
    public void hold(UUID ref, Map<Long, Integer> wanted) {
        // always in the same order, so that two orders never wait for each other
        for (var want : new TreeMap<>(wanted).entrySet()) {
            long variant = want.getKey();
            int quantity = want.getValue();
            if (quantity <= 0) {
                throw new IllegalArgumentException("Nothing to hold of " + variant);
            }
            int taken = jdbc.sql("""
                    update stock set quantity = quantity - :n, changed_at = now()
                    where variant_id = :v and quantity >= :n
                    """)
                    .param("n", quantity).param("v", variant).update();
            if (taken == 0) {
                int left = jdbc.sql("select quantity from stock where variant_id = :v").param("v", variant)
                        .query(Integer.class).optional().orElse(0);
                throw new Short(variant, left);
            }
            jdbc.sql("insert into stock_hold (ref, variant_id, quantity) values (:r, :v, :n)")
                    .param("r", ref).param("v", variant).param("n", quantity).update();
        }
        wanted.keySet().forEach(v -> events.publishEvent(new StockChanged(v)));
    }

    /** The things held are sold. False when they were released before, such as for an order that lapsed. */
    @Transactional
    public boolean sell(UUID ref) {
        return jdbc.sql("update stock_hold set state = 'sold', changed_at = now() where ref = :r and state = 'held'")
                .param("r", ref).update() > 0;
    }

    /**
     * Takes the things of a hold that was released again, all or nothing, such as for an order that lapsed a moment
     * before its money came. False, with nothing taken, when one of them has too few left now, or nothing was released.
     * The caller goes on in the same transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean again(UUID ref) {
        var wanted = new TreeMap<Long, Integer>();
        jdbc.sql("select variant_id, quantity from stock_hold where ref = :r and state = 'released' for update")
                .param("r", ref)
                .query(rs -> {
                    wanted.put(rs.getLong("variant_id"), rs.getInt("quantity"));
                });
        if (wanted.isEmpty()) {
            return false;
        }
        // locked in the same order as hold takes them, so that the two never wait for each other; and all are looked
        // at before anything is taken
        var left = new HashMap<Long, Integer>();
        jdbc.sql("select variant_id, quantity from stock where variant_id in (:v) order by variant_id for update")
                .param("v", wanted.keySet())
                .query(rs -> {
                    left.put(rs.getLong("variant_id"), rs.getInt("quantity"));
                });
        for (var want : wanted.entrySet()) {
            if (left.getOrDefault(want.getKey(), 0) < want.getValue()) {
                return false;
            }
        }
        for (var want : wanted.entrySet()) {
            jdbc.sql("update stock set quantity = quantity - :n, changed_at = now() where variant_id = :v")
                    .param("n", want.getValue()).param("v", want.getKey()).update();
        }
        jdbc.sql("update stock_hold set state = 'held', changed_at = now() where ref = :r and state = 'released'")
                .param("r", ref).update();
        wanted.keySet().forEach(v -> events.publishEvent(new StockChanged(v)));
        return true;
    }

    /** The things held can be bought again. Asked again, nothing more comes back. */
    @Transactional
    public void release(UUID ref) {
        free(ref, "held");
    }

    /**
     * The things sold go back on the shelf, such as for an order that was cancelled before it left the shop. Asked
     * again, nothing more comes back.
     */
    @Transactional
    public void cancel(UUID ref) {
        free(ref, "sold");
    }

    private void free(UUID ref, String state) {
        var freed = new ArrayList<>(jdbc.sql("""
                update stock_hold set state = 'released', changed_at = now()
                where ref = :r and state = :state
                returning variant_id, quantity
                """)
                .param("r", ref)
                .param("state", state)
                .query((rs, n) -> new Freed(rs.getLong("variant_id"), rs.getInt("quantity")))
                .list());
        freed.sort((a, b) -> Long.compare(a.variant(), b.variant()));
        for (var f : freed) {
            jdbc.sql("update stock set quantity = quantity + :n, changed_at = now() where variant_id = :v")
                    .param("n", f.quantity()).param("v", f.variant()).update();
        }
        freed.forEach(f -> events.publishEvent(new StockChanged(f.variant())));
    }
}

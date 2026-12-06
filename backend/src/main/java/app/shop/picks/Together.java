package app.shop.picks;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * What shoppers often buy together. An order counts once it was confirmed, while it is on its way and once it was
 * delivered: not while it waits for its code or its money, nor when it was cancelled or did not reach the shopper, nor
 * once its shopper deleted their account and it is kept for the law only. Each mobile number counts once, however often
 * it bought the two.
 */
@Service
public class Together {

    /** A pair is told only when at least so many different shoppers bought both in one order. */
    public static final int FEWEST_SHOPPERS = 3;
    /** Only the orders of the last year count, so that what is told is about what is bought now. */
    public static final Duration YEAR = Duration.ofDays(365);
    /** At most so many products are told for one question; the shop shows fewer. */
    static final int MOST = 40;

    /**
     * A product bought in one order with one of the products asked about: "with" is that one, and "shoppers" how many
     * different shoppers bought the two together.
     */
    public record Pair(long product, long with, int shoppers) {}

    private final JdbcClient jdbc;
    private final Clock clock;

    Together(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * The other products that at least {@link #FEWEST_SHOPPERS} shoppers bought in one order with one of these, those of
     * the most shoppers first. Each comes once, with the one of these that most of them bought it with. Shoppers are
     * counted for each pair alone, never added up over several of these.
     */
    public List<Pair> boughtWith(Collection<Long> products) {
        if (products.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                select product, bought_with, shoppers
                from (select distinct on (vb.product_id)
                             vb.product_id as product, va.product_id as bought_with, count(distinct o.phone) as shoppers
                      from orders o
                      join order_item ia on ia.order_id = o.id
                      join product_variant va on va.id = ia.variant_id
                      join order_item ib on ib.order_id = o.id
                      join product_variant vb on vb.id = ib.variant_id
                      where va.product_id in (:products) and vb.product_id not in (:products)
                        and o.status in ('confirmed', 'packed', 'shipped', 'out', 'delivered')
                        and o.hidden_at is null and o.placed_at > :since
                      group by vb.product_id, va.product_id
                      having count(distinct o.phone) >= :fewest
                      order by vb.product_id, shoppers desc, va.product_id) pairs
                order by shoppers desc, product
                limit :most
                """)
                .param("products", products)
                .param("since", Timestamp.from(clock.instant().minus(YEAR)))
                .param("fewest", FEWEST_SHOPPERS)
                .param("most", MOST)
                .query((rs, n) -> new Pair(rs.getLong("product"), rs.getLong("bought_with"), rs.getInt("shoppers")))
                .list();
    }
}

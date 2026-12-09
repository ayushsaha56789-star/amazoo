package app.shop.picks;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Goes well with this: for each product, the other products the shop's team chose to show next to it, in their order.
 * It is the team's choice alone, so nothing in it comes from shoppers. Whether a choice may be made, and the log of who
 * made it, is for the admin website; here it is only kept.
 */
@Service
public class GoesWith {

    /** At most so many for one product: a row on the page of a product shows no more. */
    public static final int MOST = 8;

    private final JdbcClient jdbc;

    GoesWith(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The products chosen to go with this one, in their order. */
    public List<Long> of(long product) {
        return jdbc.sql("select other_id from goes_with where product_id = :product order by position")
                .param("product", product).query(Long.class).list();
    }

    /** The products chosen to go with each of these, in their order; a product without any is not in the answer. */
    public Map<Long, List<Long>> of(Collection<Long> products) {
        var chosen = new LinkedHashMap<Long, List<Long>>();
        if (products.isEmpty()) {
            return chosen;
        }
        jdbc.sql("select product_id, other_id from goes_with where product_id in (:products) order by product_id, position")
                .param("products", products)
                .query((rs, n) -> chosen.computeIfAbsent(rs.getLong("product_id"), p -> new ArrayList<>())
                        .add(rs.getLong("other_id")))
                .list();
        return chosen;
    }

    /**
     * The new list of a product, in its order, in place of the one before. The caller has checked it: at most
     * {@link #MOST}, each once, and not the product itself; the database refuses anything else.
     */
    @Transactional
    public void choose(long product, List<Long> others) {
        jdbc.sql("delete from goes_with where product_id = :product").param("product", product).update();
        for (int at = 0; at < others.size(); at++) {
            jdbc.sql("insert into goes_with (product_id, other_id, position) values (:product, :other, :at)")
                    .param("product", product).param("other", others.get(at)).param("at", at).update();
        }
    }

    /** Whether no product has a list yet, so that the sample shop may give its samples theirs. */
    public boolean none() {
        return jdbc.sql("select not exists (select 1 from goes_with)").query(Boolean.class).single();
    }
}

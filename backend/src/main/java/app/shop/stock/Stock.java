package app.shop.stock;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import app.shop.platform.Refused;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** How many of each variant are left. The database refuses to go below zero. */
@Service
public class Stock {

    private static final int MOST = 1_000_000;

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    Stock(JdbcClient jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    /** A variant without a row has none left. */
    public Map<Long, Integer> left(Collection<Long> variants) {
        var found = new HashMap<Long, Integer>();
        variants.forEach(v -> found.put(v, 0));
        if (!variants.isEmpty()) {
            jdbc.sql("select variant_id, quantity from stock where variant_id in (:ids)").param("ids", variants)
                    .query(rs -> {
                        found.put(rs.getLong("variant_id"), rs.getInt("quantity"));
                    });
        }
        return found;
    }

    @Transactional
    public void set(long variant, int quantity) {
        if (quantity < 0 || quantity > MOST) {
            throw new Refused("quantity", "The stock is a whole number from 0 to 10 lakh.");
        }
        jdbc.sql("""
                insert into stock (variant_id, quantity) values (:v, :q)
                on conflict (variant_id) do update set quantity = excluded.quantity, changed_at = now()
                """)
                .param("v", variant).param("q", quantity).update();
        events.publishEvent(new StockChanged(variant));
    }
}

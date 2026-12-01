package app.shop.price;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.shop.delivery.Delivery;
import app.shop.platform.Refused;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The only place that says what a thing costs. Prices never come from a browser. */
@Service
public class Prices {

    /** "Lowest in 30 days" looks back this far. */
    public static final int LOOK_BACK_DAYS = 30;
    private static final BigDecimal MOST = new BigDecimal("1000000");

    private final JdbcClient jdbc;
    private final Delivery delivery;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    Prices(JdbcClient jdbc, Delivery delivery, Clock clock, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.delivery = delivery;
        this.clock = clock;
        this.events = events;
    }

    public Map<Long, BigDecimal> now(Collection<Long> variants) {
        var found = new HashMap<Long, BigDecimal>();
        if (!variants.isEmpty()) {
            jdbc.sql("select variant_id, amount from price where variant_id in (:ids)").param("ids", variants)
                    .query(rs -> {
                        found.put(rs.getLong("variant_id"), rs.getBigDecimal("amount"));
                    });
        }
        return found;
    }

    public DoorPrice atTheDoor(BigDecimal items) {
        var charge = delivery.charge(items);
        return new DoorPrice(items, charge, items.add(charge));
    }

    /** The prices of the last 30 days, oldest first. The first one starts where the 30 days start. */
    public List<PastPrice> past(long variant) {
        var start = clock.instant().atZone(Delivery.INDIA).toLocalDate().minusDays(LOOK_BACK_DAYS);
        return jdbc.sql("""
                select greatest(valid_from, :start) as since, amount from price_history
                where variant_id = :variant and (valid_to is null or valid_to > :start)
                order by valid_from
                """)
                .param("variant", variant)
                .param("start", start.atStartOfDay(Delivery.INDIA).toOffsetDateTime())
                .query((rs, i) -> new PastPrice(
                        rs.getObject("since", OffsetDateTime.class).atZoneSameInstant(Delivery.INDIA).toLocalDate(),
                        rs.getBigDecimal("amount")))
                .list();
    }

    @Transactional
    public void set(long variant, BigDecimal amount) {
        set(variant, amount, clock.instant());
    }

    /** Also for prices that were already valid before the shop kept a history of its own. */
    @Transactional
    public void set(long variant, BigDecimal amount, Instant from) {
        var money = checked(amount);
        var at = OffsetDateTime.ofInstant(from, ZoneOffset.UTC);
        var same = jdbc.sql("select amount from price where variant_id = :v for update").param("v", variant)
                .query(BigDecimal.class).optional().filter(now -> now.compareTo(money) == 0).isPresent();
        if (same) {
            return;
        }
        jdbc.sql("update price_history set valid_to = greatest(valid_from, :at) where variant_id = :v and valid_to is null")
                .param("v", variant).param("at", at).update();
        jdbc.sql("insert into price_history (variant_id, amount, valid_from) values (:v, :amount, :at)")
                .param("v", variant).param("amount", money).param("at", at).update();
        jdbc.sql("""
                insert into price (variant_id, amount, changed_at) values (:v, :amount, :at)
                on conflict (variant_id) do update set amount = excluded.amount, changed_at = excluded.changed_at
                """)
                .param("v", variant).param("amount", money).param("at", at).update();
        events.publishEvent(new PriceChanged(variant));
    }

    private static BigDecimal checked(BigDecimal amount) {
        if (amount.signum() <= 0 || amount.compareTo(MOST) > 0 || amount.stripTrailingZeros().scale() > 2) {
            throw new Refused("price", "A price is more than ₹0 and has at most two digits after the point.");
        }
        return amount.setScale(2, RoundingMode.UNNECESSARY);
    }
}

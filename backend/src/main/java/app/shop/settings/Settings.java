package app.shop.settings;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** What the owner can change without a programmer. Read often and changed rarely, so kept for a few seconds. */
@Service
public class Settings {

    private static final Duration FRESH = Duration.ofSeconds(10);

    private final JdbcClient jdbc;
    private final Clock clock;
    private volatile @Nullable Snapshot snapshot;

    private record Snapshot(Map<String, String> values, Instant until) {}

    Settings(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public String shopName() {
        return text("shop.name");
    }

    public BigDecimal deliveryCharge() {
        return amount("delivery.charge");
    }

    /** From this value of the items on, delivery is free. */
    public BigDecimal freeDeliveryFrom() {
        return amount("delivery.free-from");
    }

    public String homePin() {
        return text("delivery.home-pin");
    }

    public int mostOfOne() {
        return Integer.parseInt(text("order.most-of-one"));
    }

    public BigDecimal cashLimit() {
        return amount("order.cash-limit");
    }

    /** Sentences the home page offers to try. */
    public List<String> searchExamples() {
        return text("search.examples").lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
    }

    private BigDecimal amount(String key) {
        return new BigDecimal(text(key)).setScale(2);
    }

    private String text(String key) {
        var value = values().get(key);
        if (value == null) {
            throw new IllegalStateException("The setting " + key + " is missing");
        }
        return value;
    }

    private Map<String, String> values() {
        var s = snapshot;
        var now = clock.instant();
        if (s == null || now.isAfter(s.until)) {
            var read = new HashMap<String, String>();
            jdbc.sql("select key, value from shop_setting").query(rs -> {
                read.put(rs.getString("key"), rs.getString("value"));
            });
            s = new Snapshot(Map.copyOf(read), now.plus(FRESH));
            snapshot = s;
        }
        return s.values;
    }
}

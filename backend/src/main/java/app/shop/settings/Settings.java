package app.shop.settings;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** What the owner can change without a programmer. Read often and changed rarely, so kept for a few seconds. */
@Service
public class Settings {

    private static final Duration FRESH = Duration.ofSeconds(10);

    private final JdbcClient jdbc;
    private final Clock clock;
    /** Marks the request that changes settings, until its change is saved or undone. */
    private final Object changing = new Object();
    private final Object lock = new Object();
    /** How many changes were saved or undone: values read before one of them are not kept after it. */
    private long done;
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

    /**
     * Who sells, as the invoices name them, from the owner and their accountant. Each may be empty until then: the
     * invoice then names the shop, without tax.
     */
    public record Seller(String legalName, String address, String gstin, String returnAddress) {}

    public Seller seller() {
        return new Seller(text("seller.legal-name"), text("seller.address"), text("seller.gstin"),
                text("seller.return-address"));
    }

    /**
     * How shoppers reach a person: customer care, and the grievance officer that the e-commerce rules ask for. Each may
     * be empty until the owner writes it.
     */
    public record Care(String phone, String email, String hours, String officerName, String officerDesignation,
            String officerPhone, String officerEmail) {}

    public Care care() {
        return new Care(text("care.phone"), text("care.email"), text("care.hours"), text("grievance.name"),
                text("grievance.designation"), text("grievance.phone"), text("grievance.email"));
    }

    /**
     * How the texts are registered on the DLT platform: the sender ID phones show (the header, such as AMAZOO), and the
     * ID of the business there (the principal entity). Each is empty until the owner writes it.
     */
    public record Sender(String header, String entity) {}

    public Sender sender() {
        return new Sender(text("sms.header"), text("sms.entity"));
    }

    /** The start of every invoice number: AZ. */
    public String invoicePrefix() {
        return text("invoice.prefix");
    }

    /**
     * Changes settings that exist. From then on the request that changes them reads them from the database, its change
     * included, and keeps them for nobody else. The other requests go on with the values saved before, and read them
     * again as soon as the change is saved or undone.
     */
    @Transactional
    public void change(Map<String, String> changed) {
        changed.forEach((key, value) -> {
            int rows = jdbc.sql("update shop_setting set value = :value, changed_at = now() where key = :key")
                    .param("key", key).param("value", value).update();
            if (rows != 1) {
                throw new IllegalArgumentException("There is no setting " + key);
            }
        });
        if (!TransactionSynchronizationManager.hasResource(changing)) {
            TransactionSynchronizationManager.bindResource(changing, Boolean.TRUE);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    TransactionSynchronizationManager.unbindResourceIfPossible(changing);
                    forget();
                }
            });
        }
    }

    /**
     * What the shop takes of what a seller sells, once the owner sets it. Empty while it is not set, as it is at first:
     * the code has no number for it, and no seller sells before it is set.
     */
    public Optional<BigDecimal> commission() {
        var value = values().get("marketplace.commission");
        return value == null || value.isBlank() ? Optional.empty() : Optional.of(new BigDecimal(value.strip()));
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
        if (TransactionSynchronizationManager.hasResource(changing)) {
            return read();
        }
        var s = snapshot;
        if (s != null && !clock.instant().isAfter(s.until)) {
            return s.values;
        }
        long before;
        synchronized (lock) {
            before = done;
        }
        var values = read();
        var until = clock.instant().plus(FRESH);
        synchronized (lock) {
            // a change saved or undone meanwhile may have come after the reading, so the next request reads again
            if (done == before) {
                snapshot = new Snapshot(values, until);
            }
        }
        return values;
    }

    private Map<String, String> read() {
        var read = new HashMap<String, String>();
        jdbc.sql("select key, value from shop_setting").query(rs -> {
            read.put(rs.getString("key"), rs.getString("value"));
        });
        return Map.copyOf(read);
    }

    private void forget() {
        synchronized (lock) {
            done++;
            snapshot = null;
        }
    }
}

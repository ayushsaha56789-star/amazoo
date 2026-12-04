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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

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
     * Changes settings that exist. This server reads them again at once, and again when the change is saved or undone,
     * so that no request keeps the old values, or values that were never saved, for long.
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
        snapshot = null;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                snapshot = null;
            }
        });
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

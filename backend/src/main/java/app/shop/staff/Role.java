package app.shop.staff;

import java.util.Locale;

/** What a person works on. The owner may do everything. */
public enum Role {
    OWNER, PRODUCTS, PRICES;

    String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    static Role of(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }
}

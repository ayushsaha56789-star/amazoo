package app.shop.staff;

import java.util.Locale;

/**
 * What a person works on. The owner may do everything. PACKING sees the orders, with the addresses on them, and takes
 * returns back; MONEY sends the money of a return, and sees where it goes.
 */
public enum Role {
    OWNER, PRODUCTS, PRICES, PACKING, MONEY;

    String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    static Role of(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }
}

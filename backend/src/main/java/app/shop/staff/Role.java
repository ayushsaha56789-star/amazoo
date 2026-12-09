package app.shop.staff;

import java.util.Locale;

/**
 * What a person works on. The owner may do everything. PACKING sees the orders, with the addresses on them, and takes
 * returns back; MONEY sends the money of a return, and sees where it goes; ANSWERS answers the complaints of shoppers,
 * and sees the texts that went to their phones. SELLER is the account of a seller on the shop, and nothing else: it sees
 * only its own seller page, never the work of the staff, and only the Sellers page of the owners gives it.
 */
public enum Role {
    OWNER, PRODUCTS, PRICES, PACKING, MONEY, ANSWERS, SELLER;

    String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    static Role of(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }
}

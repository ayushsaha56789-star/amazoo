package app.shop.platform;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

/** How the shop writes an amount for people, in messages and texts alike. */
public final class Rupees {

    private Rupees() {}

    /** ₹5,000, ₹1,00,000 and ₹849.50: Indian grouping, and paise only when there are some. */
    public static String of(BigDecimal amount) {
        var exact = amount.setScale(2, RoundingMode.HALF_UP);
        var whole = exact.toBigInteger().toString();
        int paise = exact.remainder(BigDecimal.ONE).movePointRight(2).intValue();
        var grouped = new StringBuilder();
        if (whole.length() <= 3) {
            grouped.append(whole);
        } else {
            var head = whole.substring(0, whole.length() - 3);
            for (int i = 0; i < head.length(); i++) {
                if (i > 0 && (head.length() - i) % 2 == 0) {
                    grouped.append(',');
                }
                grouped.append(head.charAt(i));
            }
            grouped.append(',').append(whole.substring(whole.length() - 3));
        }
        return "₹" + grouped + (paise == 0 ? "" : String.format(Locale.ROOT, ".%02d", paise));
    }
}

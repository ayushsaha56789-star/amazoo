package app.shop.papers;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;

/** An amount in words, as invoices in India write it: Rupees One Lakh Twenty Three Thousand and Fifty Paise Only. */
final class Words {

    private static final String[] ONES = {"", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine",
            "Ten", "Eleven", "Twelve", "Thirteen", "Fourteen", "Fifteen", "Sixteen", "Seventeen", "Eighteen",
            "Nineteen"};

    private static final String[] TENS = {"", "", "Twenty", "Thirty", "Forty", "Fifty", "Sixty", "Seventy", "Eighty",
            "Ninety"};

    private Words() {}

    /** Rupees Two Hundred Ninety Five and Seventy Six Paise Only; Rupees Zero Only for nothing. */
    static String rupees(BigDecimal amount) {
        var exact = amount.abs().setScale(2, RoundingMode.HALF_UP);
        long whole = exact.longValue();
        int paise = exact.remainder(BigDecimal.ONE).movePointRight(2).intValue();
        return "Rupees " + (whole == 0 && paise > 0 ? "" : indian(whole) + (paise > 0 ? " and " : ""))
                + (paise > 0 ? below100(paise) + " Paise" : "") + " Only";
    }

    /** In crores, lakhs, thousands and hundreds: 1,23,45,678 is One Crore Twenty Three Lakh Forty Five Thousand... */
    private static String indian(long n) {
        if (n == 0) {
            return "Zero";
        }
        var parts = new ArrayList<String>();
        long crores = n / 1_00_00_000;
        long rest = n % 1_00_00_000;
        if (crores > 0) {
            parts.add(indian(crores) + " Crore");
        }
        int lakhs = (int) (rest / 1_00_000);
        int thousands = (int) (rest % 1_00_000 / 1000);
        int hundreds = (int) (rest % 1000 / 100);
        int below = (int) (rest % 100);
        if (lakhs > 0) {
            parts.add(below100(lakhs) + " Lakh");
        }
        if (thousands > 0) {
            parts.add(below100(thousands) + " Thousand");
        }
        if (hundreds > 0) {
            parts.add(ONES[hundreds] + " Hundred");
        }
        if (below > 0) {
            parts.add(below100(below));
        }
        return String.join(" ", parts);
    }

    private static String below100(int n) {
        return n < 20 ? ONES[n] : TENS[n / 10] + (n % 10 > 0 ? " " + ONES[n % 10] : "");
    }
}

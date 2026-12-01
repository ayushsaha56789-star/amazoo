package app.shop.search;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

/** One thing that was understood, shown as one chip. */
record Wish(Kind kind, String value, String label) {

    private static final Pattern PRICE = Pattern.compile("(\\d{0,7})-(\\d{0,7})");

    /** Names the chip in the address of the page, such as "colour:red". */
    String key() {
        return kind.code() + ":" + value;
    }

    /** A price at the door, from one amount to another. Its value is "-500", "300-" or "300-500". */
    static Wish price(@Nullable BigDecimal from, @Nullable BigDecimal to) {
        String label;
        if (from != null && to != null) {
            label = rupees(from) + " to " + rupees(to) + " at your door";
        } else if (from != null) {
            label = "From " + rupees(from) + " at your door";
        } else if (to != null) {
            label = "Up to " + rupees(to) + " at your door";
        } else {
            throw new IllegalArgumentException("A price has at least one end");
        }
        return new Wish(Kind.PRICE, digits(from) + "-" + digits(to), label);
    }

    /** Reads a price that came back from the address of a page. */
    static Optional<Wish> price(String value) {
        var ends = PRICE.matcher(value);
        return ends.matches() && value.length() > 1 ? Optional.of(price(amount(ends.group(1)), amount(ends.group(2))))
                : Optional.empty();
    }

    boolean holds(BigDecimal door) {
        var ends = value.split("-", 2);
        var from = amount(ends[0]);
        var to = amount(ends[1]);
        return (from == null || door.compareTo(from) >= 0) && (to == null || door.compareTo(to) <= 0);
    }

    /** ₹1,20,000: groups of two, the last one of three. */
    static String rupees(BigDecimal amount) {
        var digits = amount.toPlainString();
        int head = Math.max(0, digits.length() - 3);
        var front = digits.substring(0, head).replaceAll("(?<=\\d)(?=(?:\\d\\d)+$)", ",");
        return "₹" + front + (head > 0 ? "," : "") + digits.substring(head);
    }

    private static String digits(@Nullable BigDecimal amount) {
        return amount == null ? "" : amount.toPlainString();
    }

    private static @Nullable BigDecimal amount(String digits) {
        return digits.isEmpty() ? null : new BigDecimal(digits);
    }
}

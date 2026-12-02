package app.shop.backoffice;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;

import app.shop.catalogue.Product;
import app.shop.catalogue.Product.Variant;

import org.jspecify.annotations.Nullable;

/** How the admin website writes amounts, names and lists in sentences of the activity log and in its messages. */
final class Phrases {

    private static final int SHORT = 80;

    private Phrases() {}

    /** ₹1,00,000 and ₹849.50: Indian grouping, and paise only when there are some. */
    static String rupees(@Nullable BigDecimal amount) {
        if (amount == null) {
            return "none";
        }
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

    /** "Cotton kurta, Yellow M", or only the name of the product when it comes in one kind only. */
    static String name(Product product, Variant variant) {
        var kind = (variant.colour() + " " + variant.size()).strip();
        return kind.isEmpty() ? product.name() : product.name() + ", " + kind;
    }

    /** "a, b and c". */
    static String list(List<String> parts) {
        return switch (parts.size()) {
            case 0 -> "";
            case 1 -> parts.getFirst();
            default -> String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.getLast();
        };
    }

    /** Long texts are cut for the log, so a line stays a line. */
    static String brief(String text) {
        var plain = text.strip().replaceAll("\\s+", " ");
        return plain.length() <= SHORT ? plain : plain.substring(0, SHORT - 1).strip() + "…";
    }

    static String state(Product.State state) {
        return switch (state) {
            case DRAFT -> "Draft";
            case LIVE -> "On sale";
            case STOPPED -> "Off sale";
        };
    }
}

package app.shop.search;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Makes words comparable: small letters, no accents, "750 ml" in one spelling, one form for one and many. */
final class Words {

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\p{N}]+");
    private static final Pattern MEASURE = Pattern.compile("(?<![\\p{L}\\p{N}.])(\\d+(?:\\.\\d+)?)\\s*(ml|litres?|liters?|ltrs?|l"
            + "|kgs?|grams?|gms?|g|cms?|mm|inch(?:es)?|feet|ft|watts?|w|gb|tb|mah|pcs|pieces?)(?![\\p{L}\\p{N}])");

    private Words() {}

    static String plain(String text) {
        var bare = Normalizer.normalize(text, Normalizer.Form.NFKD).replaceAll("[\\u0300-\\u036f]+", "");
        var small = Normalizer.normalize(bare, Normalizer.Form.NFC).toLowerCase(Locale.ROOT).replaceAll("[\\u0027\\u2019`]", "");
        return MEASURE.matcher(small).replaceAll(m -> m.group(1).replace('.', 'p') + unit(m.group(2)));
    }

    /** The words as they are written. */
    static List<String> split(String text) {
        var found = new ArrayList<String>();
        var matcher = WORD.matcher(plain(text));
        while (matcher.find()) {
            found.add(matcher.group());
        }
        return found;
    }

    static List<String> roots(String text) {
        return split(text).stream().map(Words::root).toList();
    }

    static Set<String> roots(Collection<String> texts) {
        var found = new LinkedHashSet<String>();
        texts.forEach(t -> found.addAll(roots(t)));
        return found;
    }

    /** How a phrase is looked up. */
    static String key(String text) {
        return String.join(" ", roots(text));
    }

    /** "bottles" and "bottle" are the same word. */
    static String root(String word) {
        int n = word.length();
        if (n < 4 || !word.endsWith("s") || word.endsWith("ss") || word.endsWith("us") || word.endsWith("is")) {
            return word;
        }
        if (word.endsWith("ies") && n > 4) {
            return word.substring(0, n - 3) + "y";
        }
        boolean two = word.endsWith("sses") || word.endsWith("shes") || word.endsWith("ches") || word.endsWith("xes");
        return word.substring(0, n - (two ? 2 : 1));
    }

    static String capital(String text) {
        return text.isEmpty() ? text : text.substring(0, 1).toUpperCase(Locale.ROOT) + text.substring(1);
    }

    private static String unit(String written) {
        return switch (written) {
            case "litre", "litres", "liter", "liters", "ltr", "ltrs" -> "l";
            case "kgs" -> "kg";
            case "gram", "grams", "gm", "gms" -> "g";
            case "cms" -> "cm";
            case "inches" -> "inch";
            case "feet" -> "ft";
            case "watt", "watts" -> "w";
            case "piece", "pieces" -> "pcs";
            default -> written;
        };
    }
}

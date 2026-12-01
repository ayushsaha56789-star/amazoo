package app.shop.search;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import app.shop.catalogue.Product;

import org.jspecify.annotations.Nullable;

/**
 * Every word the shop knows: first the word list, then what the products say about themselves. One phrase has one
 * meaning, for the sentence of a shopper and for the text of a product alike.
 */
final class Vocabulary {

    /** A phrase has no more words than this. */
    static final int LONGEST = 4;

    /** "written" is how the word is spelled in the list or on the product. */
    record Entry(Kind kind, String value, String label, String written) {

        Wish wish() {
            return new Wish(kind, value, label);
        }
    }

    private static final Map<String, List<String>> SIZE_NAMES = Map.of("small", List.of("s"), "medium", List.of("m"),
            "large", List.of("l"), "extra large", List.of("xl"), "extra small", List.of("xs"), "xxl", List.of("2xl"),
            "2xl", List.of("xxl"), "xxxl", List.of("3xl"), "3xl", List.of("xxxl"), "free", List.of("free size", "one size"));

    private final TreeMap<String, Entry> entries = new TreeMap<>();
    private final Set<String> described = new HashSet<>();
    private final Map<String, Integer> often = new HashMap<>();
    private final Map<String, String> labels = new HashMap<>();
    private final Map<String, String> sizes = new HashMap<>();

    Vocabulary(Collection<Meaning> list, Collection<Product> products) {
        list.forEach(m -> m.words().forEach(w -> learn(w, m.kind(), m.value(), m.label())));
        products.forEach(p -> p.tags().forEach(t -> kind(t).ifPresent(k -> learn(t.value(), k, t.value(), ""))));
        products.forEach(p -> p.variants().forEach(v -> {
            learn(v.colour(), Kind.COLOUR, v.colour(), "");
            sizes.putIfAbsent(v.size().toLowerCase(Locale.ROOT), v.size());
        }));
        products.forEach(p -> learn(p.label().countryOfOrigin(), Kind.ORIGIN, p.label().countryOfOrigin(), ""));
        products.forEach(p -> Words.split(p.category().name() + " " + p.name() + " " + p.label().commonName())
                .forEach(w -> learn(w, Kind.WORD, w, "")));
        products.forEach(p -> described.addAll(Words.roots(p.summary() + " " + String.join(" ", p.facts()))));
        products.forEach(p -> phrases(p).forEach(key -> often.merge(key, 1, Integer::sum)));
        sizes.remove("");
    }

    /** The meaning of these words together. */
    @Nullable Entry exact(List<String> words) {
        return entries.get(Words.key(String.join(" ", words)));
    }

    /** A word that stands only in descriptions. */
    @Nullable Entry described(String word) {
        var root = Words.root(word);
        return described.contains(root) ? new Entry(Kind.WORD, root, Words.capital(word), word) : null;
    }

    /** The word somebody has begun to type. The last one may be very short, the others have to be nearly complete. */
    @Nullable Entry begun(String word, boolean last) {
        if (word.length() < (last ? 3 : 4)) {
            return null;
        }
        return entries.subMap(word, true, word + Character.MAX_VALUE, false).entrySet().stream()
                .filter(e -> single(e.getKey()) && e.getValue().kind() != Kind.SKIP)
                .filter(e -> last || word.length() * 10 >= e.getKey().length() * 6)
                .min(Comparator.<Map.Entry<String, Entry>>comparingInt(e -> -often(e.getKey()))
                        .thenComparingInt(e -> e.getKey().length()).thenComparing(Map.Entry::getKey))
                .map(Map.Entry::getValue).orElse(null);
    }

    /** Two known words that were written as one. */
    @Nullable List<Entry> split(String word) {
        for (int cut = word.length() - 3; cut >= 3; cut--) {
            var first = entries.get(Words.root(word.substring(0, cut)));
            var second = entries.get(Words.root(word.substring(cut)));
            if (first != null && second != null && first.kind() != Kind.SKIP && second.kind() != Kind.SKIP) {
                return List.of(first, second);
            }
        }
        return null;
    }

    /** The word that was probably meant. Short words have to be right, long ones may have one or two mistakes. */
    @Nullable Entry nearest(String word) {
        var found = nearestTo(Words.root(word));
        return found == null ? nearestTo(word) : found;
    }

    private @Nullable Entry nearestTo(String word) {
        int most = word.length() <= 3 ? 0 : word.length() <= 7 ? 1 : 2;
        String best = null;
        int bestAway = most + 1;
        for (var e : entries.entrySet()) {
            var key = e.getKey();
            if (most == 0 || !single(key) || Math.abs(key.length() - word.length()) > most || !sameStart(word, key)) {
                continue;
            }
            int away = Spelling.away(word, key);
            if (away < bestAway || away == bestAway && best != null && better(key, best, word)) {
                best = key;
                bestAway = away;
            }
        }
        return best == null ? null : entries.get(best);
    }

    /** People rarely get the first letter wrong. Only long words are found in spite of it. */
    private static boolean sameStart(String word, String key) {
        return word.charAt(0) == key.charAt(0) || word.length() >= 8
                || key.length() > 1 && word.charAt(0) == key.charAt(1) && word.charAt(1) == key.charAt(0);
    }

    private boolean better(String key, String than, String word) {
        boolean skip = entry(key).kind() == Kind.SKIP;
        if (skip != (entry(than).kind() == Kind.SKIP)) {
            return !skip;
        }
        int common = common(key, word) - common(than, word);
        return common != 0 ? common > 0 : often(key) > often(than);
    }

    private static int common(String a, String b) {
        int n = 0;
        while (n < a.length() && n < b.length() && a.charAt(n) == b.charAt(n)) {
            n++;
        }
        return n;
    }

    /** The size as the shop writes it. People also say "medium" for M. */
    Optional<String> size(String said) {
        var key = said.toLowerCase(Locale.ROOT);
        return Optional.ofNullable(sizes.get(key)).or(() -> SIZE_NAMES.getOrDefault(key, List.of()).stream()
                .filter(sizes::containsKey).map(sizes::get).findFirst());
    }

    /** What a chip says when its key comes from the address of the page. */
    String label(Kind kind, String value) {
        return labels.getOrDefault(kind.code() + ":" + value, plainLabel(kind, value));
    }

    /** Everything this text says, as keys of wishes. */
    Set<String> said(String text) {
        var roots = Words.roots(text);
        var found = new LinkedHashSet<String>();
        roots.forEach(r -> found.add("word:" + r));
        for (var key : phrases(roots)) {
            var entry = entries.get(key);
            if (entry != null && entry.kind() != Kind.SKIP && !entry.kind().order()) {
                found.add(entry.wish().key());
            }
        }
        return found;
    }

    /** The one value this text has in this kind: "Navy blue" is the colour "blue". */
    String value(Kind kind, String text) {
        var words = Words.split(text);
        for (int from = 0; from < words.size(); from++) {
            var entry = exact(words.subList(from, words.size()));
            if (entry != null && entry.kind() == kind) {
                return entry.value();
            }
        }
        return Words.key(text);
    }

    static Optional<Kind> kind(Product.Tag tag) {
        return switch (tag.kind()) {
            case "word" -> Optional.of(Kind.WORD);
            case "use" -> Optional.of(Kind.USE);
            case "person" -> Optional.of(Kind.PERSON);
            case "material" -> Optional.of(Kind.MATERIAL);
            case "occasion" -> Optional.of(Kind.OCCASION);
            default -> Optional.empty();
        };
    }

    private void learn(String word, Kind kind, String value, String label) {
        var key = Words.key(word);
        if (key.isEmpty() || key.chars().filter(c -> c == ' ').count() >= LONGEST) {
            return;
        }
        var written = word.toLowerCase(Locale.ROOT);
        var said = label.isEmpty() ? plainLabel(kind, value) : label.replace("{word}", written);
        var entry = new Entry(kind, Words.key(value), said, written);
        if (entries.putIfAbsent(key, entry) == null) {
            labels.putIfAbsent(entry.wish().key(), said);
        }
    }

    private static String plainLabel(Kind kind, String value) {
        return switch (kind) {
            case USE, PERSON, OCCASION -> "For " + value;
            case COLOUR -> "In " + value.toLowerCase(Locale.ROOT);
            case ORIGIN -> "Made in " + Words.capital(value);
            case SIZE -> "Size " + value;
            default -> Words.capital(value);
        };
    }

    private static Set<String> phrases(Product p) {
        var found = new HashSet<String>();
        found.addAll(phrases(Words.roots(p.name())));
        found.addAll(phrases(Words.roots(p.label().commonName())));
        found.addAll(phrases(Words.roots(p.category().name())));
        p.tags().forEach(t -> found.add(Words.key(t.value())));
        p.variants().forEach(v -> found.add(Words.key(v.colour())));
        return found;
    }

    private static Set<String> phrases(List<String> roots) {
        var found = new LinkedHashSet<String>();
        for (int from = 0; from < roots.size(); from++) {
            for (int to = from + 1; to <= Math.min(roots.size(), from + LONGEST); to++) {
                found.add(String.join(" ", roots.subList(from, to)));
            }
        }
        return found;
    }

    private Entry entry(String key) {
        return Optional.ofNullable(entries.get(key)).orElseThrow();
    }

    private int often(String key) {
        return often.getOrDefault(key, 0);
    }

    private static boolean single(String key) {
        return key.indexOf(' ') < 0;
    }
}

package app.shop.search;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Stream;

import app.shop.search.Found.Filter;
import app.shop.search.Found.Option;
import app.shop.search.Round.Look;

/** What can be picked, and how many products each choice leaves. */
final class Filters {

    private static final List<String> LETTERS = List.of("xxs", "xs", "s", "m", "l", "xl", "xxl", "2xl", "xxxl", "3xl", "4xl", "5xl");
    private static final List<Integer> STEPS = List.of(200, 300, 500, 750, 1000, 1500, 2000, 3000, 5000, 10_000, 20_000, 50_000, 100_000);
    private static final int MOST_PRICES = 5;
    private static final int MOST_OPTIONS = 12;

    private final Round round;
    private final Vocabulary vocabulary;
    private final Collection<Wish> wishes;

    private Filters(Round round, Vocabulary vocabulary, Collection<Wish> wishes) {
        this.round = round;
        this.vocabulary = vocabulary;
        this.wishes = wishes;
    }

    /** A choice between fewer than two things is not shown. Only the country of origin always is: the rules ask for it. */
    static List<Filter> of(Round round, Vocabulary vocabulary, Collection<Wish> wishes) {
        var f = new Filters(round, vocabulary, wishes);
        return Stream.of(
                new Filter(Kind.PRICE.code(), "Price at your door", f.prices()),
                new Filter(Kind.SIZE.code(), "Size", f.sizes()),
                new Filter(Kind.COLOUR.code(), "Colour", f.colours()),
                new Filter(Kind.USE.code(), "What it is for", f.uses()),
                new Filter(Kind.ORIGIN.code(), "Country of origin", f.origins()))
                .filter(x -> x.options().size() > (x.kind().equals(Kind.ORIGIN.code()) ? 0 : 1) || x.options().stream().anyMatch(Option::on))
                .toList();
    }

    private List<Option> sizes() {
        return options(Kind.SIZE, l -> l.offers().stream().map(Shelf.Offer::size), Function.identity(), v -> "").stream()
                .sorted(Comparator.comparingInt(o -> sizeOrder(o.label()))).toList();
    }

    private static int sizeOrder(String size) {
        int letter = LETTERS.indexOf(size.toLowerCase(Locale.ROOT));
        return letter >= 0 ? letter : size.matches("\\d{1,4}") ? 100 + Integer.parseInt(size) : 20_000;
    }

    private List<Option> colours() {
        var hex = new HashMap<String, String>();
        round.without(Kind.COLOUR).forEach(l -> l.offers().forEach(o -> hex.putIfAbsent(o.colourValue(), o.hex())));
        return options(Kind.COLOUR, l -> hex.keySet().stream().filter(c -> l.offers().stream().anyMatch(o -> Round.inColour(l.item(), o, c))),
                Words::capital, v -> hex.getOrDefault(v, ""));
    }

    private List<Option> uses() {
        var known = new LinkedHashSet<String>();
        round.without(Kind.USE).forEach(l -> known.addAll(l.item().uses()));
        return options(Kind.USE, l -> known.stream().filter(u -> l.item().says().containsKey(Kind.USE.code() + ":" + u)),
                v -> vocabulary.label(Kind.USE, v), v -> "");
    }

    private List<Option> origins() {
        return options(Kind.ORIGIN, l -> Stream.of(l.item().countryValue()), v -> vocabulary.label(Kind.ORIGIN, v), v -> "");
    }

    private List<Option> options(Kind kind, Function<Look, Stream<String>> values, Function<String, String> label,
            Function<String, String> hex) {
        var counts = new LinkedHashMap<String, Integer>();
        round.without(kind).forEach(l -> values.apply(l).filter(v -> !v.isEmpty()).distinct().forEach(v -> counts.merge(v, 1, Integer::sum)));
        picked(kind).forEach(w -> counts.putIfAbsent(w.value(), 0));
        var all = counts.entrySet().stream()
                .map(e -> new Option(kind.code() + ":" + e.getKey(), label.apply(e.getKey()), e.getValue(), on(kind, e.getKey()), hex.apply(e.getKey())))
                .sorted(Comparator.<Option>comparingInt(o -> -o.count()).thenComparing(Option::label)).toList();
        var shown = new ArrayList<>(all.subList(0, Math.min(all.size(), MOST_OPTIONS)));
        all.stream().skip(MOST_OPTIONS).filter(Option::on).forEach(shown::add);
        return shown;
    }

    /** Only amounts that make a difference, and not more of them than fit into two rows. */
    private List<Option> prices() {
        var doors = round.without(Kind.PRICE).stream()
                .map(l -> l.offers().stream().map(round::door).min(Comparator.naturalOrder()).orElseThrow()).toList();
        var useful = new ArrayList<Wish>();
        for (var step : STEPS) {
            var wish = Wish.price(null, BigDecimal.valueOf(step));
            long under = doors.stream().filter(wish::holds).count();
            if (under > 0 && under < doors.size()) {
                useful.add(wish);
            }
        }
        var chosen = new TreeSet<>(Comparator.comparing(Wish::value, Comparator.comparingInt(String::length).thenComparing(Comparator.naturalOrder())));
        for (int i = 0; i < Math.min(MOST_PRICES, useful.size()); i++) {
            chosen.add(useful.get(useful.size() <= MOST_PRICES ? i : i * (useful.size() - 1) / (MOST_PRICES - 1)));
        }
        chosen.addAll(picked(Kind.PRICE));
        return chosen.stream().map(w -> new Option(w.key(), w.label().replace(" at your door", ""),
                (int) doors.stream().filter(w::holds).count(), on(Kind.PRICE, w.value()), "")).toList();
    }

    private List<Wish> picked(Kind kind) {
        return wishes.stream().filter(w -> w.kind() == kind).toList();
    }

    private boolean on(Kind kind, String value) {
        return wishes.stream().anyMatch(w -> w.kind() == kind && w.value().equals(value));
    }
}

package app.shop.search;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.shop.price.Prices;
import app.shop.search.Ask.Order;
import app.shop.search.Shelf.Item;
import app.shop.search.Shelf.Offer;

/** One search: which products fit, and how well. */
final class Round {

    /** One condition. Of several colours, sizes, countries, materials or persons, one is enough. */
    private record Need(Kind kind, List<Wish> wishes) {}

    /** The offer of a product that fits best. "hits" are the conditions it meets, "soft" those that may be given up. */
    record Fit(Item item, Offer offer, int hits, int soft, int score, boolean all) {}

    /** A product with those of its offers that meet the conditions. */
    record Look(Item item, List<Offer> offers) {}

    private final List<Item> pool;
    private final List<Need> needs;
    private final List<Wish> order;
    private final Prices prices;
    private final Map<BigDecimal, BigDecimal> doors = new HashMap<>();
    private final List<Fit> fits;
    private final boolean near;

    Round(List<Item> items, Collection<Wish> wishes, Prices prices) {
        this.pool = items.stream().filter(i -> !i.offers().isEmpty()).toList();
        this.needs = needs(wishes);
        this.order = wishes.stream().filter(w -> w.kind().order()).toList();
        this.prices = prices;
        var best = pool.stream().map(this::fit).toList();
        var whole = best.stream().filter(Fit::all).toList();
        this.near = whole.isEmpty() && needs.size() > 1;
        this.fits = near ? closest(best) : whole;
    }

    private static List<Need> needs(Collection<Wish> wishes) {
        var needs = new ArrayList<Need>();
        var either = new LinkedHashMap<Kind, List<Wish>>();
        for (var wish : wishes) {
            if (wish.kind().either()) {
                either.computeIfAbsent(wish.kind(), k -> new ArrayList<>()).add(wish);
            } else if (!wish.kind().order()) {
                needs.add(new Need(wish.kind(), List.of(wish)));
            }
        }
        either.forEach((kind, several) -> needs.add(new Need(kind, several)));
        return needs;
    }

    private Fit fit(Item item) {
        int score = needs.stream().flatMap(n -> n.wishes.stream()).mapToInt(item::says).sum();
        return item.offers().stream().map(offer -> {
            var met = needs.stream().filter(n -> meets(item, offer, n)).toList();
            boolean hard = needs.stream().filter(n -> n.kind.hard()).allMatch(met::contains);
            int soft = hard ? (int) met.stream().filter(n -> !n.kind.hard()).count() : 0;
            return new Fit(item, offer, hard ? met.size() : 0, soft, score, met.size() == needs.size());
        }).min(Comparator.<Fit>comparingInt(f -> -f.hits).thenComparing(f -> f.offer.left() == 0)).orElseThrow();
    }

    private boolean meets(Item item, Offer offer, Need need) {
        return need.wishes.stream().anyMatch(w -> meets(item, offer, w));
    }

    private boolean meets(Item item, Offer offer, Wish wish) {
        return switch (wish.kind()) {
            case PRICE -> wish.holds(door(offer));
            case SIZE -> offer.size().equalsIgnoreCase(wish.value());
            case ORIGIN -> item.countryValue().equals(wish.value());
            case COLOUR -> inColour(item, offer, wish.value());
            default -> item.says(wish) > 0;
        };
    }

    /** A green plant is also green when only its pot has a choice of colours. */
    static boolean inColour(Item item, Offer offer, String colour) {
        return offer.colours().contains(colour) || item.says().containsKey(Kind.COLOUR.code() + ":" + colour)
                && item.offers().stream().noneMatch(o -> o.colours().contains(colour));
    }

    /** When nothing meets every condition: the products that come closest. Price and person are never given up. */
    private static List<Fit> closest(List<Fit> all) {
        int most = all.stream().mapToInt(Fit::soft).max().orElse(0);
        return all.stream().filter(f -> f.soft > 0 && f.soft >= most - 1).toList();
    }

    boolean near() {
        return near && !fits.isEmpty();
    }

    /** Sold-out products come last, in every order. */
    List<Fit> sorted(Order by) {
        var how = switch (by) {
            case PRICE -> cheapest();
            case FAST -> fastest();
            case ORIGIN -> Comparator.<Fit, String>comparing(f -> f.item.country());
            case MATCH -> match();
        };
        return sorted(how);
    }

    /** As the best match, where the products that come closer in meaning to the search come first, after the conditions. */
    List<Fit> sorted(Map<Long, Double> likeness) {
        return sorted(match(Comparator.comparingDouble(f -> -likeness.getOrDefault(f.item.id(), 0.0))));
    }

    private List<Fit> sorted(Comparator<Fit> how) {
        return fits.stream().sorted(Comparator.<Fit, Boolean>comparing(f -> f.offer.left() == 0).thenComparing(how)
                .thenComparingInt(f -> f.item.place())).toList();
    }

    private Comparator<Fit> match() {
        return match(Comparator.comparingInt(f -> -f.score));
    }

    private Comparator<Fit> match(Comparator<Fit> then) {
        var by = Comparator.<Fit>comparingInt(f -> -f.hits);
        for (var wish : order) {
            by = by.thenComparing(wish.kind() == Kind.FAST ? fastest() : cheapest());
        }
        return by.thenComparing(then);
    }

    private Comparator<Fit> cheapest() {
        return Comparator.comparing(f -> door(f.offer));
    }

    private static Comparator<Fit> fastest() {
        return Comparator.comparingInt(f -> f.item.dispatchDays());
    }

    BigDecimal door(Offer offer) {
        return doors.computeIfAbsent(offer.items(), items -> prices.atTheDoor(items).door());
    }

    /** What would be there if nothing of this kind had been picked, so that another choice can be offered. */
    List<Look> without(Kind kind) {
        if (near) {
            return fits.stream().map(f -> new Look(f.item, f.item.offers())).toList();
        }
        var rest = needs.stream().filter(n -> n.kind != kind || !n.kind.either() && n.kind != Kind.PRICE).toList();
        return pool.stream().map(i -> new Look(i, i.offers().stream().filter(o -> rest.stream().allMatch(n -> meets(i, o, n))).toList()))
                .filter(l -> !l.offers.isEmpty()).toList();
    }
}

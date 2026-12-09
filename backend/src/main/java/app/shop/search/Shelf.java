package app.shop.search;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import app.shop.catalogue.Catalogue;
import app.shop.catalogue.Product;
import app.shop.catalogue.ProductChanged;
import app.shop.price.PriceChanged;
import app.shop.price.Prices;
import app.shop.stock.Stock;
import app.shop.stock.StockChanged;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Everything that is on sale, kept in memory and ready to be searched. A change of a product, a price or the stock is
 * on the shelf with the next search; in case an event is ever missed, the shelf is filled anew every few minutes.
 */
@Component
class Shelf {

    private static final Duration FRESH = Duration.ofMinutes(5);
    private static final int NAME = 4;
    private static final int WORD_TAG = 3;
    private static final int TAG = 2;
    private static final int TEXT = 1;
    private static final Pattern ENDS = Pattern.compile("[.。।]+$");

    private final Catalogue catalogue;
    private final Prices prices;
    private final Stock stock;
    private final WordList list;
    private final Clock clock;

    private final ReentrantLock filling = new ReentrantLock();
    private final Set<Long> changed = ConcurrentHashMap.newKeySet();
    private volatile boolean old = true;
    private volatile Stand stand = new Stand(List.of(), new Vocabulary(List.of(), List.of()), Instant.MIN);

    /** One variant that can be sold. "colours" are all the names its colour goes by. */
    record Offer(long variant, String colour, String hex, String colourValue, Set<String> colours, String size,
            BigDecimal items, int left) {}

    /**
     * "says" are the keys of all wishes the product answers, and how clearly it does. "about" is all it is in words, for
     * the model that reads a search by its meaning.
     */
    record Item(long id, String department, int place, String country, String countryValue, int dispatchDays,
            Map<String, Integer> says, Set<String> uses, List<Offer> offers, String about) {

        int says(Wish wish) {
            return says.getOrDefault(wish.key(), 0);
        }
    }

    record Stand(List<Item> items, Vocabulary vocabulary, Instant until) {}

    Shelf(Catalogue catalogue, Prices prices, Stock stock, WordList list, Clock clock) {
        this.catalogue = catalogue;
        this.prices = prices;
        this.stock = stock;
        this.list = list;
        this.clock = clock;
    }

    @TransactionalEventListener(fallbackExecution = true)
    void on(ProductChanged event) {
        old = true;
    }

    @TransactionalEventListener(fallbackExecution = true)
    void on(WordList.Changed event) {
        old = true;
    }

    @TransactionalEventListener(fallbackExecution = true)
    void on(PriceChanged event) {
        changed.add(event.variantId());
    }

    @TransactionalEventListener(fallbackExecution = true)
    void on(StockChanged event) {
        changed.add(event.variantId());
    }

    Stand now() {
        if (!old && changed.isEmpty() && clock.instant().isBefore(stand.until)) {
            return stand;
        }
        filling.lock();
        try {
            return filled();
        } finally {
            filling.unlock();
        }
    }

    /** The marks are cleared before anything is read, so a change in the meantime is read by the next search. */
    private Stand filled() {
        var now = clock.instant();
        if (old || !now.isBefore(stand.until)) {
            old = false;
            changed.clear();
            stand = everything(now.plus(FRESH));
        } else if (!changed.isEmpty()) {
            var variants = Set.copyOf(changed);
            changed.removeAll(variants);
            stand = again(catalogue.productsOf(variants));
        }
        return stand;
    }

    private Stand everything(Instant until) {
        var products = catalogue.live(null, 0, Integer.MAX_VALUE);
        var vocabulary = new Vocabulary(list.lines(), products);
        var offers = offers(products, vocabulary);
        var items = new ArrayList<Item>();
        for (var p : products) {
            items.add(item(p, items.size(), vocabulary, offers.getOrDefault(p.id(), List.of())));
        }
        return new Stand(List.copyOf(items), vocabulary, until);
    }

    /** Only the prices and the stock of these products are read again. */
    private Stand again(Collection<Long> ids) {
        var offers = offers(catalogue.products(List.copyOf(ids)), stand.vocabulary);
        var items = stand.items.stream().map(i -> {
            var now = offers.get(i.id);
            return now == null ? i
                    : new Item(i.id, i.department, i.place, i.country, i.countryValue, i.dispatchDays, i.says, i.uses, now, i.about);
        }).toList();
        return new Stand(items, stand.vocabulary, stand.until);
    }

    /** A variant without a price cannot be sold, so it is not on the shelf. */
    private Map<Long, List<Offer>> offers(List<Product> products, Vocabulary vocabulary) {
        var variants = products.stream().flatMap(p -> p.activeVariants().stream()).map(Product.Variant::id).toList();
        var price = prices.now(variants);
        var left = stock.left(variants);
        var found = new HashMap<Long, List<Offer>>();
        for (var p : products) {
            found.put(p.id(), p.activeVariants().stream()
                    .map(v -> Optional.ofNullable(price.get(v.id())).map(amount -> offer(v, amount, left.getOrDefault(v.id(), 0), vocabulary)))
                    .flatMap(Optional::stream).toList());
        }
        return found;
    }

    private static Offer offer(Product.Variant v, BigDecimal price, int left, Vocabulary vocabulary) {
        var names = new LinkedHashSet<String>();
        var value = vocabulary.value(Kind.COLOUR, v.colour());
        names.add(value);
        names.add(Words.key(v.colour()));
        vocabulary.said(v.colour()).stream().filter(k -> k.startsWith("colour:"))
                .map(k -> k.substring("colour:".length())).forEach(names::add);
        return new Offer(v.id(), v.colour(), v.colourHex(), value, Set.copyOf(names), v.size(), price, left);
    }

    private static Item item(Product p, int place, Vocabulary vocabulary, List<Offer> offers) {
        var says = new HashMap<String, Integer>();
        heard(says, vocabulary.said(p.name()), NAME);
        heard(says, vocabulary.said(p.label().commonName()), NAME);
        for (var tag : p.tags()) {
            var kind = Vocabulary.kind(tag);
            var keys = new LinkedHashSet<>(vocabulary.said(tag.value()));
            kind.ifPresent(k -> keys.add(k.code() + ":" + Words.key(tag.value())));
            heard(says, keys, kind.equals(Optional.of(Kind.WORD)) ? WORD_TAG : TAG);
        }
        heard(says, vocabulary.said(p.category().name()), TAG);
        Stream.concat(Stream.of(p.summary()), p.facts().stream()).forEach(text -> heard(says,
                vocabulary.said(text).stream().filter(k -> k.startsWith("word:")).toList(), TEXT));
        var uses = new LinkedHashSet<String>();
        p.tags().stream().filter(t -> Vocabulary.kind(t).equals(Optional.of(Kind.USE)))
                .forEach(t -> uses.add(vocabulary.value(Kind.USE, t.value())));
        var country = p.label().countryOfOrigin();
        return new Item(p.id(), p.category().slug(), place, country, Words.key(country), p.dispatchDays(), Map.copyOf(says),
                Set.copyOf(uses), offers, about(p));
    }

    /** Its name, what it is, its department, what is said about it, its tags and its colours, one after the other. */
    private static String about(Product p) {
        var tags = p.tags().stream().map(Product.Tag::value).distinct().collect(Collectors.joining(", "));
        var colours = p.activeVariants().stream().map(Product.Variant::colour).distinct().collect(Collectors.joining(", "));
        return Stream.of(Stream.of(p.name(), p.label().commonName(), p.category().name(), p.summary()), p.facts().stream(),
                Stream.of(tags, colours)).flatMap(s -> s).map(s -> ENDS.matcher(s.strip()).replaceAll(""))
                .filter(s -> !s.isEmpty()).distinct().collect(Collectors.joining(". "));
    }

    private static void heard(Map<String, Integer> says, Collection<String> keys, int clearly) {
        keys.forEach(k -> says.merge(k, clearly, Math::max));
    }
}

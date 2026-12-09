package app.shop.search;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import app.shop.price.Prices;
import app.shop.search.Ask.Order;
import app.shop.search.Found.Chip;
import app.shop.search.Found.Hit;
import app.shop.search.Reader.Reading;
import app.shop.search.Round.Fit;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * Finds products by what people say. Nobody can pay to come first: the order depends only on the words, and on what they
 * mean.
 */
@Service
public class Search {

    /** Nobody needs a longer sentence than this, so the rest of it is not read. */
    public static final int LONGEST = 120;
    private static final int MOST_PICKS = 20;

    private final Shelf shelf;
    private final Prices prices;
    private final SearchLog log;
    private final Likeness likeness;

    Search(Shelf shelf, Prices prices, SearchLog log, Likeness likeness) {
        this.shelf = shelf;
        this.prices = prices;
        this.log = log;
        this.likeness = likeness;
    }

    /** Once the model can be asked, it reads the texts of the products on sale, before anybody searches. */
    @EventListener
    void ready(Sense.Ready ready) {
        likeness.keep(shelf.now().items());
    }

    /**
     * When the words alone find nothing, or leave some of the sentence out, the search also asks the model what the whole
     * sentence means, and shows the products that come closest to it, if they are others. Without the model, or while it
     * cannot answer, the search reads only the words.
     */
    public Found find(Ask ask) {
        return find(ask, true);
    }

    private Found find(Ask ask, boolean meaning) {
        var stand = shelf.now();
        var reading = read(ask.words(), stand.vocabulary(), ask.exact());
        var picked = ask.with().stream().limit(MOST_PICKS).flatMap(key -> pick(key, stand.vocabulary()).stream()).toList();
        var typed = reading.wishes().stream().filter(w -> !ask.without().contains(w.key()))
                .filter(w -> picked.stream().noneMatch(p -> p.key().equals(w.key()) || p.kind() == Kind.PRICE && w.kind() == Kind.PRICE))
                .toList();
        var wishes = new ArrayList<>(typed);
        wishes.addAll(picked);

        var department = stand.items().stream().filter(i -> ask.department() == null || i.department().equals(ask.department()))
                .toList();
        var round = new Round(reading.hopeless() ? List.<Shelf.Item>of() : department, wishes, prices);
        var fits = round.sorted(ask.order());
        boolean close = false;
        var words = cut(ask.words()).strip();
        if (meaning && !words.isEmpty() && (fits.isEmpty() || !reading.leftOut().isEmpty())) {
            var likeness = this.likeness.closest(words, department, stand.items());
            if (!likeness.isEmpty()) {
                var other = new Round(department.stream().filter(i -> likeness.containsKey(i.id())).toList(), wishes, prices);
                var found = ask.order() == Order.MATCH ? other.sorted(likeness) : other.sorted(ask.order());
                if (!found.isEmpty() && !ids(found).equals(ids(fits))) {
                    round = other;
                    fits = found;
                    close = true;
                }
            }
        }
        var hits = fits.stream().skip(ask.from()).limit(ask.most()).map(f -> new Hit(f.item().id(), f.offer().variant())).toList();
        var chips = wishes.stream().map(w -> new Chip(w.key(), w.label(), typed.contains(w))).toList();
        return new Found(hits, fits.size(), round.near(), chips, reading.repairs(), reading.leftOut(),
                Filters.of(round, stand.vocabulary(), wishes), close);
    }

    private static Set<Long> ids(List<Fit> fits) {
        return fits.stream().map(f -> f.item().id()).collect(Collectors.toSet());
    }

    /**
     * Remembers a search that did not find what it asked for. The shop looks for itself, whatever a browser claims, and
     * only with the words, so that the owner learns which words the search does not know, also when their meaning found
     * something.
     */
    public void missed(String words) {
        if (words.isBlank() || words.length() > LONGEST) {
            return;
        }
        var found = find(new Ask(words, null, List.of(), Set.of(), false, Order.MATCH, 0, 1), false);
        if (found.total() == 0 || found.near() || !found.leftOut().isEmpty()) {
            log.add(words, found.leftOut());
        }
    }

    private static Reading read(String words, Vocabulary vocabulary, boolean exact) {
        return Reader.read(cut(words), vocabulary, exact);
    }

    private static String cut(String words) {
        return words.substring(0, Math.min(words.length(), LONGEST));
    }

    /** A filter from the address of the page. What is not a filter is ignored. */
    private static Optional<Wish> pick(String key, Vocabulary vocabulary) {
        int colon = key.indexOf(':');
        var value = key.substring(colon + 1).strip();
        if (colon < 0 || value.isEmpty() || value.length() > LONGEST) {
            return Optional.empty();
        }
        return switch (key.substring(0, colon).toLowerCase(Locale.ROOT)) {
            case "price" -> Wish.price(value);
            case "size" -> Optional.of(new Wish(Kind.SIZE, value, "Size " + value));
            case "colour" -> Optional.of(new Wish(Kind.COLOUR, value, vocabulary.label(Kind.COLOUR, value)));
            case "use" -> Optional.of(new Wish(Kind.USE, value, vocabulary.label(Kind.USE, value)));
            case "origin" -> Optional.of(new Wish(Kind.ORIGIN, value, vocabulary.label(Kind.ORIGIN, value)));
            default -> Optional.empty();
        };
    }
}

package app.shop.backoffice;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import app.shop.backoffice.Forms.MissedSearch;
import app.shop.backoffice.Forms.Understood;
import app.shop.backoffice.Forms.WordKind;
import app.shop.backoffice.Forms.WordLine;
import app.shop.backoffice.Forms.WordText;
import app.shop.backoffice.Forms.WordsPage;
import app.shop.catalogue.Catalogue;
import app.shop.catalogue.Product;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.search.Ask;
import app.shop.search.Found;
import app.shop.search.Kind;
import app.shop.search.Meaning;
import app.shop.search.Search;
import app.shop.search.SearchLog;
import app.shop.search.WordList;
import app.shop.staff.ActivityLog;
import app.shop.staff.ActivityLog.Change;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The words the search understands, which the shop owner can teach it, and the searches that found nothing, which say
 * what to teach it next.
 */
@Service
class WordDesk {

    static final int MOST_MISSED = 200;
    private static final int MOST_SHOWN = 5;
    private static final String GONE = "This line is not in the word list any more.";

    /** In the order of the page, with what each kind does in a sentence. */
    static final List<WordKind> KINDS = List.of(
            new WordKind("word", "Means the same as",
                    "Other words for a word that is on the products, such as “brolly” for umbrella. The meaning is that word.",
                    true, true),
            new WordKind("use", "What it is for",
                    "Words for what a product is used for, such as “monsoon” for rain. The meaning is a tag of the products.",
                    true, true),
            new WordKind("person", "Who it is for",
                    "Words for a person, such as “amma” for mother. The meaning is a tag of the products.", true, true),
            new WordKind("material", "What it is made of",
                    "Words for a material, such as “sooti” for cotton. The meaning is a tag of the products.", true, true),
            new WordKind("occasion", "Occasion",
                    "Words for a day or an event, such as “shaadi” for wedding. The meaning is a tag of the products.",
                    true, true),
            new WordKind("colour", "Colour",
                    "Words for a colour, such as “laal” for red. The meaning is the colour as the products have it.", true,
                    true),
            new WordKind("origin", "Where it is made",
                    "Words for a country, such as “desi” for India. The meaning is the country of origin of the products.",
                    true, true),
            new WordKind("fast", "Fastest delivery first",
                    "Words that ask for a quick delivery, such as “tomorrow”. They put the fastest products first.", false,
                    true),
            new WordKind("cheap", "Lowest price first",
                    "Words that ask for a low price, such as “sasta”. They put the cheapest products first.", false, true),
            new WordKind("skip", "Words to leave out",
                    "Small words that say nothing about the product, such as “for” or “chahiye”.", false, false));

    private final WordList words;
    private final Search search;
    private final SearchLog searches;
    private final Catalogue catalogue;
    private final ActivityLog log;

    WordDesk(WordList words, Search search, SearchLog searches, Catalogue catalogue, ActivityLog log) {
        this.words = words;
        this.search = search;
        this.searches = searches;
        this.catalogue = catalogue;
        this.log = log;
    }

    WordsPage page() {
        var order = KINDS.stream().map(WordKind::code).toList();
        var lines = words.lines().stream().map(WordDesk::line)
                .sorted(Comparator.comparing((WordLine l) -> order.indexOf(l.kind())).thenComparing(WordLine::value))
                .toList();
        return new WordsPage(lines, KINDS);
    }

    @Transactional
    WordsPage add(WordText text) {
        long saved = words.save(new Meaning(0, kind(text.kind()), text.value(), text.label(), text.words()));
        log.write("word", saved, "Taught the search: " + about(find(saved)) + ".");
        return page();
    }

    @Transactional
    WordsPage change(long id, WordText text) {
        var before = find(id);
        long saved = words.save(new Meaning(id, kind(text.kind()), text.value(), text.label(), text.words()));
        var after = find(saved);
        var changes = new ArrayList<Change>();
        differ(changes, "Kind", name(before.kind()), name(after.kind()));
        differ(changes, "Meaning", before.value(), after.value());
        differ(changes, "Chip", before.label(), after.label());
        differ(changes, "Words", Phrases.brief(String.join(", ", before.words())), Phrases.brief(String.join(", ", after.words())));
        if (!changes.isEmpty()) {
            log.write("word", saved, "Changed what the search knows: " + about(after) + ".", changes);
        }
        return page();
    }

    @Transactional
    WordsPage remove(long id) {
        var before = find(id);
        words.remove(id);
        log.write("word", id, "The search no longer knows: " + about(before) + ".");
        return page();
    }

    /** What a shopper would see for these words: the search as it is now, with the products on sale. */
    Understood understand(String sentence) {
        var found = search.find(new Ask(sentence, null, List.of(), Set.of(), false, Ask.Order.MATCH, 0, MOST_SHOWN));
        var names = catalogue.products(found.hits().stream().map(Found.Hit::product).toList()).stream()
                .map(Product::name).toList();
        return new Understood(sentence, found.chips().stream().map(Found.Chip::label).toList(),
                found.repairs().stream().map(r -> r.typed() + " → " + r.used()).toList(), found.leftOut(), found.total(),
                found.near(), names, found.meaning());
    }

    /** The searches that found nothing or not all of it, the most frequent first. */
    List<MissedSearch> missed() {
        return searches.missed(MOST_MISSED).stream().map(m -> new MissedSearch(m.words(), m.leftOut(), m.times(), m.last()))
                .toList();
    }

    @Transactional
    void done(String sentence) {
        searches.done(sentence);
        log.write("search", 0, "Took the search “" + Phrases.brief(sentence) + "” off the list of searches that found nothing.");
    }

    private WordLine find(long id) {
        return words.lines().stream().filter(l -> l.id() == id).findFirst().map(WordDesk::line)
                .orElseThrow(() -> new NotFound(GONE));
    }

    private static WordLine line(Meaning m) {
        return new WordLine(m.id(), m.kind().name().toLowerCase(java.util.Locale.ROOT), m.value(), m.label(), m.words());
    }

    private static Kind kind(String code) {
        return KINDS.stream().filter(k -> k.code().equals(code)).findFirst()
                .map(k -> Kind.valueOf(k.code().toUpperCase(java.util.Locale.ROOT)))
                .orElseThrow(() -> new Refused("kind", "Please choose what these words are."));
    }

    private static String name(String code) {
        return KINDS.stream().filter(k -> k.code().equals(code)).map(WordKind::name).findFirst().orElse(code);
    }

    /** “Colour: laal, lal → red”. */
    private static String about(WordLine line) {
        var said = Phrases.brief(String.join(", ", line.words()));
        return name(line.kind()) + ": " + said + (line.value().isEmpty() ? "" : " → " + line.value());
    }

    private static void differ(List<Change> out, String what, String before, String after) {
        if (!before.equals(after)) {
            out.add(new Change(what, before, after));
        }
    }
}

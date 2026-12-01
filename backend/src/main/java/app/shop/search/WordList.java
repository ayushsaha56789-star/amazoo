package app.shop.search;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.shop.platform.NotFound;
import app.shop.platform.Refused;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The words the owner teaches the search. Every word stands in one line only, so it has one meaning. */
@Service
public class WordList {

    /** What a line can mean. Sizes and prices need no words. */
    public static final Set<Kind> KINDS = Set.of(Kind.WORD, Kind.USE, Kind.PERSON, Kind.MATERIAL, Kind.OCCASION, Kind.COLOUR,
            Kind.ORIGIN, Kind.FAST, Kind.CHEAP, Kind.SKIP);
    private static final int MOST_LETTERS = 60;
    private static final int MOST_WORDS = 200;

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    /** The word list is different from before. */
    record Changed() {}

    WordList(JdbcClient jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    public List<Meaning> lines() {
        return jdbc.sql("select id, kind, value, label, words from search_word order by kind, value, id")
                .query((rs, n) -> new Meaning(rs.getLong("id"), Kind.valueOf(rs.getString("kind").toUpperCase(Locale.ROOT)),
                        rs.getString("value"), rs.getString("label"), List.of((String[]) rs.getArray("words").getArray())))
                .list();
    }

    /** Writes a line. An id of 0 makes a new one. */
    @Transactional
    public long save(Meaning line) {
        var value = line.value().strip().toLowerCase(Locale.ROOT);
        var words = line.words().stream().map(w -> w.strip().toLowerCase(Locale.ROOT)).filter(w -> !w.isEmpty()).distinct().toList();
        check(line.id(), line.kind(), value, line.label(), words);
        var fields = jdbc.sql(line.id() == 0
                ? "insert into search_word (kind, value, label, words) values (:kind, :value, :label, :words) returning id"
                : "update search_word set kind = :kind, value = :value, label = :label, words = :words, changed_at = now()"
                        + " where id = :id returning id")
                .param("kind", line.kind().code()).param("value", line.kind() == Kind.ORIGIN ? line.value().strip() : value)
                .param("label", line.label().strip()).param("words", words.toArray(String[]::new));
        long id = (line.id() == 0 ? fields : fields.param("id", line.id())).query(Long.class).optional()
                .orElseThrow(() -> new NotFound("This line is not in the word list any more."));
        events.publishEvent(new Changed());
        return id;
    }

    @Transactional
    public void remove(long id) {
        if (jdbc.sql("delete from search_word where id = :id").param("id", id).update() == 0) {
            throw new NotFound("This line is not in the word list any more.");
        }
        events.publishEvent(new Changed());
    }

    private void check(long id, Kind kind, String value, String label, List<String> words) {
        if (!KINDS.contains(kind)) {
            throw new Refused("kind", "Words of this kind need no list.");
        }
        if (!kind.order() && kind != Kind.SKIP && Words.key(value).isEmpty()) {
            throw new Refused("value", "Say what these words mean.");
        }
        if (value.length() > MOST_LETTERS || label.length() > MOST_LETTERS) {
            throw new Refused("value", "This is too long. " + MOST_LETTERS + " letters are the most.");
        }
        if (words.isEmpty() || words.size() > MOST_WORDS) {
            throw new Refused("words", "A line has 1 to " + MOST_WORDS + " words.");
        }
        for (var word : words) {
            if (Words.key(word).isEmpty() || word.length() > MOST_LETTERS || Words.split(word).size() > Vocabulary.LONGEST) {
                throw new Refused("words", "“" + word + "” is not a word or a short phrase of at most " + Vocabulary.LONGEST + " words.");
            }
        }
        var taken = keys(lines().stream().filter(l -> l.id() != id).flatMap(l -> l.words().stream()).toList());
        words.stream().filter(w -> taken.contains(Words.key(w))).findFirst().ifPresent(w -> {
            throw new Refused("words", "“" + w + "” is already in another line of the list.");
        });
    }

    private static Set<String> keys(Collection<String> words) {
        var found = new HashSet<String>();
        words.forEach(w -> found.add(Words.key(w)));
        return found;
    }
}

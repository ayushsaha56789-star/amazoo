package app.shop.messages;

import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import app.shop.settings.Settings;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * How the texts are registered, as the owner copied it from the DLT platform: the sender ID that phones show (the
 * header), the ID of the business there (the principal entity), and the template ID of every text. A text is only sent
 * with the words it was registered with; when its words change, such as with a new name of the shop, it waits until it
 * is registered again. Nothing here is secret: the keys of the services are only in the settings of the server.
 */
@Service
public class Registration {

    /** The template of one text, and the words it was registered with. */
    public record Template(String id, String words, Instant at) {}

    /** A text of the list, its words to register now, and its template when there is one. */
    public record Line(SmsText text, String words, String example, @Nullable Template template) {

        /** Whether its template has the words the text has now. */
        public boolean current() {
            return template != null && template.words().equals(words);
        }
    }

    private final JdbcClient jdbc;
    private final Settings settings;

    Registration(JdbcClient jdbc, Settings settings) {
        this.jdbc = jdbc;
        this.settings = settings;
    }

    /** Every text, in the order of the list. */
    public List<Line> lines() {
        var shop = settings.shopName();
        var templates = templates();
        return Arrays.stream(SmsText.values())
                .map(text -> new Line(text, text.template(shop), text.example(shop), templates.get(text.name())))
                .toList();
    }

    /** The template of a text, when it has one. */
    public Optional<Template> template(SmsText text) {
        return Optional.ofNullable(templates().get(text.name()));
    }

    /**
     * Keeps the template IDs, which are digits; a text without one is not registered. A new ID is kept with the words
     * the text has now, and an ID that stays keeps the words it was given with.
     */
    @Transactional
    public void change(Map<SmsText, String> ids) {
        var shop = settings.shopName();
        var before = templates();
        for (var text : SmsText.values()) {
            var id = ids.getOrDefault(text, "");
            var was = before.get(text.name());
            if (id.isEmpty()) {
                jdbc.sql("delete from sms_template where text_key = :key").param("key", text.name()).update();
            } else if (was == null || !was.id().equals(id)) {
                jdbc.sql("""
                        insert into sms_template (text_key, template_id, words) values (:key, :id, :words)
                        on conflict (text_key) do update
                        set template_id = excluded.template_id, words = excluded.words, changed_at = now()
                        """)
                        .param("key", text.name()).param("id", id).param("words", text.template(shop))
                        .update();
            }
        }
    }

    private Map<String, Template> templates() {
        var templates = new HashMap<String, Template>();
        jdbc.sql("select text_key, template_id, words, changed_at from sms_template").query(rs -> {
            templates.put(rs.getString("text_key"), new Template(rs.getString("template_id"), rs.getString("words"),
                    rs.getTimestamp("changed_at").toInstant()));
        });
        return templates;
    }
}

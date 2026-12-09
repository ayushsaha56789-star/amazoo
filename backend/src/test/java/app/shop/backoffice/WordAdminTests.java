package app.shop.backoffice;

import static app.shop.backoffice.Admin.each;
import static app.shop.backoffice.Admin.strings;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;

import java.util.List;

import app.shop.ShopTest;
import app.shop.backoffice.Forms.DoneText;
import app.shop.backoffice.Forms.WordText;
import app.shop.search.FakeSense;
import app.shop.staff.ActivityLog;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** The word list of the search, and the searches that found nothing. */
@ShopTest
class WordAdminTests {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    ActivityLog log;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    FakeSense sense;

    /** The search learns only from saved words, so this test saves the line for real and takes it away at the end. */
    @Test
    void theSearchUnderstandsATaughtWordAtOnce() {
        var admin = Admin.owner(mvc, json, jdbc);
        assertThat(strings(admin.get("/words/try?q=qxzzyv").get("chips"))).doesNotContain("In yellow");
        var page = admin.post("/words", new WordText("colour", "Yellow", "", List.of(" QXZZYV ")));
        var line = each(page.get("lines")).filter(l -> strings(l.get("words")).contains("qxzzyv")).findFirst().orElseThrow();
        long id = line.get("id").asLong();
        try {
            assertThat(line.get("kind").asString()).isEqualTo("colour");
            assertThat(line.get("value").asString()).isEqualTo("yellow");
            var understood = admin.get("/words/try?q=qxzzyv");
            assertThat(understood.get("words").asString()).isEqualTo("qxzzyv");
            assertThat(strings(understood.get("chips"))).contains("In yellow");
            assertThat(strings(understood.get("leftOut"))).doesNotContain("qxzzyv");
            assertThat(log.read(null, "word", id, null)).extracting(e -> e.sentence())
                    .contains("Taught the search: Colour: qxzzyv → yellow.");
        } finally {
            admin.delete("/words/" + id);
        }
        assertThat(strings(admin.get("/words/try?q=qxzzyv").get("chips"))).doesNotContain("In yellow");
        assertThat(log.read(null, "word", id, null)).extracting(e -> e.sentence())
                .contains("The search no longer knows: Colour: qxzzyv → yellow.");
    }

    @Test
    @Transactional
    void aWordBelongsToOneLineOnly() {
        var admin = Admin.owner(mvc, json, jdbc);
        var kinds = admin.get("/words").get("kinds");
        assertThat(kinds).hasSize(10);
        assertThat(each(kinds).map(k -> k.get("code").asString())).startsWith("word").endsWith("skip");

        var added = admin.post("/words", new WordText("use", "Zq picnic", "For a picnic", List.of(" qxzzya", "QXZZYA ", "qxzzyb")));
        var line = each(added.get("lines")).filter(l -> l.get("value").asString().equals("zq picnic")).findFirst().orElseThrow();
        long id = line.get("id").asLong();
        assertThat(strings(line.get("words"))).containsExactly("qxzzya", "qxzzyb");
        assertThat(line.get("label").asString()).isEqualTo("For a picnic");

        assertThat(admin.refused(POST, "/words", new WordText("word", "zq other", "", List.of("qxzzyb")), "words"))
                .isEqualTo("“qxzzyb” is already in another line of the list.");
        assertThat(admin.refused(POST, "/words", new WordText("nonsense", "zq", "", List.of("qxzzyc")), "kind"))
                .isEqualTo("Please choose what these words are.");
        assertThat(admin.refused(POST, "/words", new WordText("use", " ", "", List.of("qxzzyc")), "value"))
                .isEqualTo("Say what these words mean.");

        var changed = admin.put("/words/" + id, new WordText("use", "zq picnic", "For a picnic", List.of("qxzzyd")));
        assertThat(each(changed.get("lines")).filter(l -> l.get("id").asLong() == id)).singleElement()
                .satisfies(l -> assertThat(strings(l.get("words"))).containsExactly("qxzzyd"));
        assertThat(log.read(null, "word", id, null)).filteredOn(e -> e.sentence().startsWith("Changed what the search knows"))
                .singleElement().satisfies(e -> assertThat(e.changes())
                        .containsExactly(new ActivityLog.Change("Words", "qxzzya, qxzzyb", "qxzzyd")));

        assertThat(admin.send(PUT, "/words/999999999", new WordText("use", "zq", "", List.of("qxzzye"))))
                .hasStatus(HttpStatus.NOT_FOUND);
        admin.delete("/words/" + id);
        assertThat(admin.send(DELETE, "/words/" + id, null)).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    @Transactional
    void aSearchThatFoundNothingWaitsUntilSomebodyDealtWithIt() {
        var admin = Admin.owner(mvc, json, jdbc);
        assertThat(mvc.post().uri("/api/shop/missed").contentType(MediaType.APPLICATION_JSON)
                .content("{\"q\":\"qxzzyv wrrbl\"}")).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(each(admin.get("/searches")).filter(m -> m.get("words").asString().equals("qxzzyv wrrbl")))
                .singleElement().satisfies(m -> {
                    assertThat(m.get("times").asInt()).isPositive();
                    assertThat(m.get("leftOut").asString()).contains("wrrbl");
                });

        assertThat(admin.send(POST, "/searches/done", new DoneText("qxzzyv wrrbl"))).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(each(admin.get("/searches")).map(m -> m.get("words").asString())).doesNotContain("qxzzyv wrrbl");
        assertThat(log.read(null, "search", 0L, null)).extracting(e -> e.sentence())
                .contains("Took the search “qxzzyv wrrbl” off the list of searches that found nothing.");
    }

    /** With the fake model of the tests, which knows an umbrella in Hindi. */
    @Test
    void tryingASentenceSaysWhenTheMeaningFoundIt() {
        var admin = Admin.owner(mvc, json, jdbc);
        assertThat(admin.get("/words/try?q=छाता").get("meaning").asBoolean()).isFalse();
        sense.on();
        try {
            var understood = admin.get("/words/try?q=छाता");
            assertThat(understood.get("meaning").asBoolean()).isTrue();
            assertThat(strings(understood.get("leftOut"))).containsExactly("छाता");
            assertThat(strings(understood.get("products"))).containsExactly("Wide umbrella, one-hand open");
        } finally {
            sense.off();
        }
    }
}

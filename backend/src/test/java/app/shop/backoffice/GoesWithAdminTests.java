package app.shop.backoffice;

import static app.shop.backoffice.Admin.each;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.PUT;

import java.util.List;

import app.shop.ShopTest;
import app.shop.backoffice.Forms.Sequence;
import app.shop.staff.ActivityLog;
import app.shop.staff.ActivityLog.Change;
import app.shop.staff.Role;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Goes well with this, as the admin website changes it: who may change products chooses the other products, puts them
 * in order and takes them away, and the log says who did. Every test is undone after it.
 */
@ShopTest
@Transactional
class GoesWithAdminTests {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    ActivityLog log;

    @Autowired
    JdbcClient jdbc;

    private long mug;
    private long kadhai;
    private long lamp;
    private long plant;

    @BeforeEach
    void withoutTheSamplesChoices() {
        jdbc.sql("delete from goes_with").update();
        mug = id("chai-mug-320-ml");
        kadhai = id("iron-kadhai-24-cm");
        lamp = id("reading-lamp-warm-light");
        plant = id("table-plant-with-clay-pot");
    }

    @Test
    void theTeamAddsOrdersAndTakesAwayWhatGoesWithAProduct() {
        var keeper = Admin.owner(mvc, json, jdbc).with(Role.PRODUCTS);
        var path = "/products/" + mug + "/goes-with";
        var none = keeper.get(path);
        assertThat(ids(none)).isEmpty();
        assertThat(none.get("most").asInt()).isEqualTo(8);

        var added = keeper.put(path, new Sequence(List.of(lamp, kadhai)));
        assertThat(ids(added)).containsExactly(lamp, kadhai);
        var first = added.get("rows").get(0);
        assertThat(first.get("name").asString()).isEqualTo("Reading lamp, warm light");
        assertThat(first.get("department").asString()).isEqualTo("Home");
        assertThat(first.get("state").asString()).isEqualTo("live");
        assertThat(first.get("photo").get("alt").asString()).isNotBlank();

        assertThat(ids(keeper.put(path, new Sequence(List.of(kadhai, plant, lamp))))).containsExactly(kadhai, plant, lamp);
        assertThat(ids(keeper.get(path))).as("as it was kept").containsExactly(kadhai, plant, lamp);
        assertThat(ids(keeper.put(path, new Sequence(List.of(kadhai, lamp))))).containsExactly(kadhai, lamp);
        // the same list again changes nothing, and is not in the log
        keeper.put(path, new Sequence(List.of(kadhai, lamp)));
        assertThat(ids(keeper.put(path, new Sequence(List.of())))).isEmpty();

        var entries = log.read(keeper.account(), "product", mug, null).reversed();
        assertThat(entries).extracting(e -> e.sentence()).containsOnly("Changed what goes well with “Chai mug, 320 ml”.")
                .hasSize(4);
        assertThat(entries).extracting(e -> e.changes().getFirst()).containsExactly(
                new Change("Goes well with this", "None", "Reading lamp, warm light, Iron kadhai, 24 cm"),
                new Change("Goes well with this", "Reading lamp, warm light, Iron kadhai, 24 cm",
                        "Iron kadhai, 24 cm, Table plant with clay pot, Reading lamp, warm light"),
                new Change("Goes well with this", "Iron kadhai, 24 cm, Table plant with clay pot, Reading lamp, warm light",
                        "Iron kadhai, 24 cm, Reading lamp, warm light"),
                new Change("Goes well with this", "Iron kadhai, 24 cm, Reading lamp, warm light", "None"));
    }

    @Test
    void aListHasAtMostEightOtherProductsEachOnce() {
        var owner = Admin.owner(mvc, json, jdbc);
        var path = "/products/" + mug + "/goes-with";
        var others = jdbc.sql("select id from product where id <> :mug order by id").param("mug", mug)
                .query(Long.class).list();
        assertThat(others).hasSizeGreaterThan(8);
        assertThat(owner.refused(PUT, path, new Sequence(others.subList(0, 9)), "ids"))
                .isEqualTo("At most 8 products can go with one product.");
        assertThat(ids(owner.put(path, new Sequence(others.subList(0, 8))))).hasSize(8);
        assertThat(owner.refused(PUT, path, new Sequence(List.of(lamp, mug)), "ids"))
                .isEqualTo("A product cannot go with itself.");
        assertThat(owner.refused(PUT, path, new Sequence(List.of(lamp, kadhai, lamp)), "ids"))
                .isEqualTo("Each product can be in the list once.");
        assertThat(owner.refused(PUT, path, new Sequence(List.of(lamp, 987_654_321L)), "ids"))
                .isEqualTo("One of these products does not exist any more. Please load the page again.");
        assertThat(ids(owner.get(path))).as("nothing refused was kept").isEqualTo(others.subList(0, 8));

        assertThat(owner.send(GET, "/products/987654321/goes-with", null)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(owner.send(PUT, "/products/987654321/goes-with", new Sequence(List.of(lamp))))
                .hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void onlyWhoMayChangeProductsChangesThem() {
        var admin = Admin.owner(mvc, json, jdbc);
        var path = "/products/" + mug + "/goes-with";
        admin.put(path, new Sequence(List.of(lamp)));
        var reader = admin.with();
        assertThat(ids(reader.get(path))).as("every member of the staff may look").containsExactly(lamp);
        assertThat(reader.send(PUT, path, new Sequence(List.of(plant)))).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(admin.with(Role.PRICES).send(PUT, path, new Sequence(List.of(plant)))).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(admin.with(Role.PRODUCTS).sendWithoutToken(PUT, path, new Sequence(List.of(plant))))
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(admin.nobody().send(GET, path, null)).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(ids(admin.get(path))).containsExactly(lamp);
    }

    private static List<Long> ids(JsonNode list) {
        return each(list.get("rows")).map(r -> r.get("id").asLong()).toList();
    }

    private long id(String slug) {
        return jdbc.sql("select id from product where slug = :slug").param("slug", slug).query(Long.class).single();
    }
}

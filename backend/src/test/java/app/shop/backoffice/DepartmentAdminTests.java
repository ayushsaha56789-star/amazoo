package app.shop.backoffice;

import static app.shop.backoffice.Admin.each;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;

import java.util.List;

import app.shop.ShopTest;
import app.shop.backoffice.Forms.DepartmentText;
import app.shop.backoffice.Forms.Sequence;
import app.shop.staff.ActivityLog;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The departments of the shop, as the admin website changes them. Every test is undone after it. */
@ShopTest
@Transactional
class DepartmentAdminTests {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    ActivityLog log;

    @Autowired
    JdbcClient jdbc;

    static JsonNode named(JsonNode list, String name) {
        return each(list).filter(d -> d.get("name").asString().equals(name)).findFirst().orElseThrow();
    }

    static List<Long> ids(JsonNode list) {
        return each(list).map(d -> d.get("id").asLong()).toList();
    }

    @Test
    void aDepartmentIsAddedRenamedOrderedAndRemoved() {
        var admin = Admin.owner(mvc, json, jdbc);
        var added = admin.post("/departments", new DepartmentText("  Zq   garden  "));
        var garden = named(added, "Zq garden");
        long id = garden.get("id").asLong();
        assertThat(garden.get("slug").asString()).isEqualTo("zq-garden");
        assertThat(garden.get("products").asInt()).isZero();
        assertThat(ids(added).getLast()).isEqualTo(id);
        assertThat(admin.refused(POST, "/departments", new DepartmentText("zq GARDEN"), "name"))
                .isEqualTo("There is already a department called “Zq garden”.");
        assertThat(admin.refused(POST, "/departments", new DepartmentText("   "), "name"))
                .isEqualTo("Please give the department a name.");

        var renamed = named(admin.put("/departments/" + id, new DepartmentText("Zq outdoor")), "Zq outdoor");
        assertThat(renamed.get("id").asLong()).isEqualTo(id);
        assertThat(renamed.get("slug").asString()).as("links people saved keep working").isEqualTo("zq-garden");

        var order = ids(admin.get("/departments")).reversed();
        assertThat(ids(admin.put("/departments", new Sequence(order)))).isEqualTo(order);
        assertThat(admin.refused(PUT, "/departments", new Sequence(order.subList(1, order.size())), "order"))
                .isEqualTo("The departments changed in the meantime. Please open the page again.");

        assertThat(ids(admin.delete("/departments/" + id))).doesNotContain(id);
        assertThat(admin.send(DELETE, "/departments/" + id, null)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(admin.send(PUT, "/departments/" + id, new DepartmentText("Zq gone"))).hasStatus(HttpStatus.NOT_FOUND);

        assertThat(log.read(admin.account(), "department", id, null)).as("the log names who did it")
                .extracting(e -> e.sentence()).contains("Added the department “Zq garden”.",
                        "Renamed the department “Zq garden” to “Zq outdoor”.", "Removed the department “Zq outdoor”.");
        assertThat(log.read(null, "department", 0L, null)).extracting(e -> e.sentence())
                .contains("Changed the order of the departments.");
    }

    @Test
    void aDepartmentWithProductsStays() {
        var admin = Admin.owner(mvc, json, jdbc);
        var full = each(admin.get("/departments")).filter(d -> d.get("products").asInt() > 0).findFirst().orElseThrow();
        assertThat(full.get("live").asInt()).isPositive();
        assertThat(admin.refused(DELETE, "/departments/" + full.get("id").asLong(), null, "department"))
                .startsWith("This department still has ").endsWith("to another department first.");
    }
}

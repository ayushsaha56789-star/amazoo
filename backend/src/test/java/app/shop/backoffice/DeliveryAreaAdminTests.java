package app.shop.backoffice;

import static app.shop.backoffice.Admin.each;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;

import java.util.List;

import app.shop.ShopTest;
import app.shop.backoffice.DeliveryAreaController.DeliveryAreaText;
import app.shop.backoffice.DeliveryAreaController.NewDeliveryArea;
import app.shop.backoffice.DeliveryAreaController.RegionsText;
import app.shop.delivery.Delivery;
import app.shop.platform.NotFound;
import app.shop.staff.ActivityLog;
import app.shop.staff.ActivityLog.Change;
import app.shop.staff.Role;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Where the shop delivers, as owners set it on the admin website. Every test is undone after it, so the sample areas
 * stay as they are for the other tests: Bengaluru and the other big towns, and not Pune (411001).
 */
@ShopTest
@Transactional
class DeliveryAreaAdminTests {

    private static final String PREFIX = "Write the first 1 to 6 digits of the PIN codes, such as 560 for Bengaluru.";
    private static final String REGIONS = "Only the regions 1 to 8 of India can be added at once.";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    ActivityLog log;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Delivery delivery;

    static JsonNode area(JsonNode list, String prefix) {
        return each(list.get("areas")).filter(a -> a.get("prefix").asString().equals(prefix)).findFirst().orElseThrow();
    }

    static List<String> prefixes(JsonNode array) {
        return each(array).map(a -> a.get("prefix").asString()).toList();
    }

    @Test
    void anAreaIsAddedChangedAndRemoved() {
        var admin = Admin.owner(mvc, json, jdbc);
        assertThatThrownBy(() -> delivery.area("799101")).isInstanceOf(NotFound.class);

        var added = admin.post("/delivery-areas", new NewDeliveryArea(" 799 101 ", "  Zq   town ", 2));
        var zq = area(added, "799101");
        assertThat(zq.get("place").asString()).isEqualTo("Zq town");
        assertThat(zq.get("extraDays").asInt()).isEqualTo(2);
        assertThat(prefixes(added.get("areas"))).as("in the order of their digits").isSorted().contains("560", "700");
        var found = delivery.area("799101");
        assertThat(found.place()).isEqualTo("Zq town");
        assertThat(found.extraDays()).isEqualTo(2);
        assertThat(found.town()).isTrue();
        assertThatThrownBy(() -> delivery.area("799102")).as("only PIN codes that start with all its digits")
                .isInstanceOf(NotFound.class);

        assertThat(admin.refused(POST, "/delivery-areas", new NewDeliveryArea("799101", "Zq other", 0), "prefix"))
                .isEqualTo("PIN codes that start with 799101 are in the list already, as Zq town: change that one.");
        for (var wrong : List.of("", "0799", "1234567", "56o", "56-0")) {
            assertThat(admin.refused(POST, "/delivery-areas", new NewDeliveryArea(wrong, "Zq", 0), "prefix")).as(wrong)
                    .isEqualTo(PREFIX);
        }
        assertThat(admin.refused(POST, "/delivery-areas", new NewDeliveryArea("90", "Zq", 0), "prefix"))
                .isEqualTo("PIN codes that start with 9 are of the Army Postal Service, which couriers do not reach.");
        assertThat(admin.refused(POST, "/delivery-areas", new NewDeliveryArea("798", " \u200b ", 0), "place"))
                .isEqualTo("Please write the place, such as Bengaluru.");
        assertThat(admin.refused(POST, "/delivery-areas", new NewDeliveryArea("798", "x".repeat(41), 0), "place"))
                .isEqualTo("A place has at most 40 letters.");
        assertThat(admin.refused(POST, "/delivery-areas", new NewDeliveryArea("798", "Zq", 31), "extraDays"))
                .isEqualTo("The extra days are a whole number from 0 to 30.");
        assertThat(admin.refused(POST, "/delivery-areas", new NewDeliveryArea("798", "Zq", -1), "extraDays"))
                .isEqualTo("The extra days are a whole number from 0 to 30.");

        var changed = area(admin.put("/delivery-areas/799101", new DeliveryAreaText(" Zq  city ", 4)), "799101");
        assertThat(changed.get("place").asString()).isEqualTo("Zq city");
        assertThat(changed.get("extraDays").asInt()).isEqualTo(4);
        assertThat(delivery.area("799101").place()).isEqualTo("Zq city");
        // saved again as it is: nothing changed, so the log has no line for it
        admin.put("/delivery-areas/799101", new DeliveryAreaText("Zq city", 4));
        assertThat(admin.refused(PUT, "/delivery-areas/799101", new DeliveryAreaText("", 4), "place"))
                .isEqualTo("Please write the place, such as Bengaluru.");
        assertThat(admin.send(PUT, "/delivery-areas/799102", new DeliveryAreaText("Zq", 0))).hasStatus(HttpStatus.NOT_FOUND);

        assertThat(prefixes(admin.delete("/delivery-areas/799101").get("areas"))).doesNotContain("799101");
        assertThatThrownBy(() -> delivery.area("799101")).hasMessage("We do not deliver to 799101 yet.");
        assertThat(admin.send(DELETE, "/delivery-areas/799101", null)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(admin.send(DELETE, "/delivery-areas/abc", null)).hasStatus(HttpStatus.NOT_FOUND);

        var lines = log.read(admin.account(), "delivery area", 799101L, null);
        assertThat(lines).as("the log names who did it, newest first").extracting(e -> e.sentence()).containsExactly(
                "Removed the delivery area “Zq city”: PIN codes that start with 799101.",
                "Changed the delivery area of PIN codes that start with 799101.",
                "Added the delivery area “Zq town”: PIN codes that start with 799101, with 2 extra working days.");
        assertThat(lines.get(1).changes()).containsExactly(new Change("Place", "Zq town", "Zq city"),
                new Change("Extra days", "2", "4"));
    }

    @Test
    void allOfIndiaAddsTheRegionsThatAreMissingAndChangesNothingElse() {
        var admin = Admin.owner(mvc, json, jdbc);
        var before = admin.get("/delivery-areas");
        assertThat(prefixes(before.get("missing"))).containsExactly("1", "2", "3", "4", "5", "6", "7", "8");
        assertThat(each(before.get("missing")).map(r -> r.get("place").asString()).toList()).containsExactly(
                "North India", "North India", "West India", "West and Central India", "South India", "South India",
                "East and North-East India", "East India");
        assertThatThrownBy(() -> delivery.area("411001")).isInstanceOf(NotFound.class);

        var after = admin.post("/delivery-areas/regions", new RegionsText(List.of("1", "2", "3", "4", "5", "6", "7", "8")));
        assertThat(after.get("missing").isEmpty()).isTrue();
        assertThat(prefixes(after.get("areas"))).as("a region comes before its towns").isSorted()
                .containsSubsequence("4", "400", "5", "560", "6");

        // the longest start that fits counts: Bengaluru stays Bengaluru, and Pune is in the west now
        assertThat(delivery.area("560001").place()).isEqualTo("Bengaluru");
        var pune = delivery.area("411001");
        assertThat(pune.place()).isEqualTo("West and Central India");
        assertThat(pune.extraDays()).isEqualTo(3);
        assertThat(pune.town()).isFalse();
        assertThat(delivery.area("799101").extraDays()).as("the north-east is further away").isEqualTo(5);
        assertThatThrownBy(() -> delivery.area("999999")).as("the Army Postal Service").isInstanceOf(NotFound.class);

        // a region is not the town of an address: the checkout guesses the state only
        var page = admin.read(mvc.get().uri("/api/shop/checkout").param("pin", "411001").exchange());
        assertThat(page.has("city")).isFalse();
        assertThat(page.get("state").asString()).isEqualTo("Maharashtra");
        assertThat(admin.read(mvc.get().uri("/api/shop/checkout").param("pin", "560001").exchange()).get("city")
                .asString()).isEqualTo("Bengaluru");

        // pressed again, nothing is added, and a region an owner changed stays as it is
        admin.put("/delivery-areas/5", new DeliveryAreaText("Zq south", 2));
        var again = admin.post("/delivery-areas/regions", new RegionsText(List.of("5")));
        assertThat(area(again, "5").get("place").asString()).isEqualTo("Zq south");
        assertThat(area(again, "5").get("extraDays").asInt()).isEqualTo(2);

        for (var wrong : List.of(List.of("9"), List.of("12"), List.of("1", "x"), List.<String>of())) {
            assertThat(admin.refused(POST, "/delivery-areas/regions", new RegionsText(wrong), "regions")).as("%s", wrong)
                    .isEqualTo(REGIONS);
        }

        assertThat(log.read(admin.account(), "delivery area", 4L, null)).extracting(e -> e.sentence()).containsExactly(
                "Added the delivery area “West and Central India”: PIN codes that start with 4, with 3 extra working days.");
        assertThat(log.read(admin.account(), "delivery area", 5L, null)).extracting(e -> e.sentence()).containsExactly(
                "Changed the delivery area of PIN codes that start with 5.",
                "Added the delivery area “South India”: PIN codes that start with 5, with 3 extra working days.");
    }

    @Test
    void onlyOwnersSeeOrChangeWhereTheShopDelivers() {
        var owner = Admin.owner(mvc, json, jdbc);
        var others = owner.with(Role.PRODUCTS, Role.PRICES, Role.PACKING, Role.MONEY, Role.ANSWERS);
        var zq = new NewDeliveryArea("799101", "Zq town", 0);
        assertThat(others.send(GET, "/delivery-areas", null)).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(others.send(POST, "/delivery-areas", zq)).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(others.send(POST, "/delivery-areas/regions", new RegionsText(List.of("4")))).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(owner.nobody().send(POST, "/delivery-areas", zq)).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(owner.sendWithoutToken(POST, "/delivery-areas", zq)).as("from a page of another website")
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThatThrownBy(() -> delivery.area("799101")).isInstanceOf(NotFound.class);
        assertThatThrownBy(() -> delivery.area("411001")).isInstanceOf(NotFound.class);
    }
}

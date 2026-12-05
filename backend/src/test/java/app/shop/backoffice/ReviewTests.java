package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import jakarta.servlet.http.Cookie;

import app.shop.ShopTest;
import app.shop.orders.Orders;
import app.shop.reviews.Reviews;
import app.shop.staff.Role;
import app.shop.stock.Stock;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reviews from real buyers: only an account whose order with the product was delivered writes about it, and a person
 * of the shop reads every review, and every change of it, before it shows. Photos are made smaller and go once taken
 * away; a deleted account takes its reviews and their photos with it.
 */
@ShopTest
class ReviewTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\..*");
    private static final Pattern SIGN_IN_CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\..*");
    private static final Map<String, String> ADDRESS = Map.of("name", "Asha Rao", "house", "Flat 12, Lake View",
            "area", "", "city", "Bengaluru", "state", "Karnataka", "pin", "560001");
    private static final String MINE = "/api/shop/reviews";
    private static final String WRITE = MINE + "/" + MUG;
    private static final String SHOWN = "/api/shop/products/" + MUG + "/reviews";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Stock stock;

    @Autowired
    Orders orders;

    @Autowired
    Reviews reviews;

    @Autowired
    Clock clock;

    @Value("${shop.media.folder}")
    String media;

    @Test
    void onlyAShopperWhoReceivedAProductWritesAboutIt() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            var shopper = new Browser();
            // a guest has no reviews and writes none
            assertThat(read(shopper.get(MINE)).get("written")).isEmpty();
            assertThat(refused(shopper.put(WRITE, form(5, "", "", "Asha")), "phone"))
                    .isEqualTo("Please sign in first, with the mobile number of your order.");

            shopper.add(mug, 1);
            var number = shopper.buy(phone());
            // on its way, not yet
            assertThat(read(shopper.get(WRITE)).get("notYet").asString()).isEqualTo(
                    "You can review a product once it was delivered to you.");
            assertThat(refused(shopper.put(WRITE, form(5, "", "", "Asha")), "product"))
                    .isEqualTo("You can review a product once it was delivered to you.");
            assertThat(read(shopper.get(MINE)).get("toWrite")).isEmpty();

            deliver(number);
            var toWrite = read(shopper.get(MINE)).get("toWrite");
            assertThat(Admin.each(toWrite).map(p -> p.get("slug").asString())).containsExactly(MUG);
            var start = read(shopper.get(WRITE));
            assertThat(start.hasNonNull("notYet")).isFalse();
            assertThat(start.hasNonNull("review")).isFalse();
            // the name above it, until they write another: the first name and the first letter of the last
            assertThat(start.get("name").asString()).isEqualTo("Asha R.");
            assertThat(start.get("mostPhotos").asInt()).isEqualTo(Reviews.MOST_PHOTOS);
            assertThat(Admin.strings(start.get("rules"))).contains("• " + Reviews.HideReason.PERSONAL.words());

            for (int stars : new int[] {0, 6}) {
                assertThat(refused(shopper.put(WRITE, form(stars, "", "", "Asha")), "stars"))
                        .isEqualTo("Please choose 1 to 5 stars.");
            }
            assertThat(refused(shopper.put(WRITE, form(4, "", "", "  ")), "name")).startsWith("Please write the name");
            assertThat(refused(shopper.put(WRITE, form(4, "x".repeat(81), "", "Asha")), "title"))
                    .isEqualTo("A title has at most 80 letters.");
            assertThat(refused(shopper.put(WRITE, form(4, "", "x".repeat(2001), "Asha")), "words"))
                    .isEqualTo("A review has at most 2000 letters.");

            var title = title();
            var written = read(shopper.put(WRITE, form(4, "  " + title + "  ", "Holds a big cup.\n\nStays hot.",
                    "Asha R.")));
            assertThat(written.get("state").asString()).isEqualTo("WAITING");
            assertThat(written.get("stars").asInt()).isEqualTo(4);
            assertThat(written.get("title").asString()).isEqualTo(title);
            assertThat(written.get("words").asString()).isEqualTo("Holds a big cup.\n\nStays hot.");
            assertThat(written.hasNonNull("reason")).isFalse();
            var mine = read(shopper.get(MINE));
            assertThat(mine.get("toWrite")).isEmpty();
            assertThat(Admin.each(mine.get("written")).map(r -> r.get("title").asString())).containsExactly(title);
            // nobody else sees it before a person of the shop read it
            assertThat(card(title)).isNull();
        });
    }

    @Test
    void theShopReadsEveryReviewAndEveryChangeBeforeItShows() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            var shopper = received(mug);
            var title = title();
            read(shopper.put(WRITE, form(4, title, "Holds a big cup.", "Asha R.")));
            var owner = Admin.owner(mvc, json, jdbc);
            var answers = owner.with(Role.ANSWERS);
            // the words of shoppers, maybe with a phone number in them, are for who answers shoppers
            assertThat(owner.with(Role.PACKING).send(HttpMethod.GET, "/reviews", null)).hasStatus(HttpStatus.FORBIDDEN);

            var queue = answers.get("/reviews");
            assertThat(queue.get("state").asString()).isEqualTo("WAITING");
            assertThat(queue.get("waiting").asInt()).isPositive();
            assertThat(queue.get("reasons")).hasSize(Reviews.HideReason.values().length);
            var waiting = staffReview(queue, title);
            long id = waiting.get("id").asLong();
            assertThat(waiting.get("version").asInt()).isOne();
            assertThat(waiting.get("slug").asString()).isEqualTo(MUG);
            assertThat(waiting.get("name").asString()).isEqualTo("Asha R.");
            var path = "/reviews/" + id;
            assertThat(answers.refused(HttpMethod.POST, path + "/hide", Map.of("version", 1), "reason"))
                    .isEqualTo("Please choose why the review is not shown.");

            // the shopper changed it a moment ago: what was read is not what would show
            read(shopper.put(WRITE, form(3, title, "Holds a big cup, but the handle got hot.", "Asha R.")));
            assertThat(answers.refused(HttpMethod.POST, path + "/show", Map.of("version", 1), "version"))
                    .isEqualTo("The shopper changed this review a moment ago. Please read it again.");
            var again = answers.get(path);
            assertThat(again.get("version").asInt()).isEqualTo(2);
            var shown = answers.post(path + "/show", Map.of("version", 2));
            assertThat(shown.get("state").asString()).isEqualTo("SHOWN");
            assertThat(shown.hasNonNull("checkedBy")).isTrue();
            // pressed twice, shown once
            answers.post(path + "/show", Map.of("version", 2));
            assertThat(logged(id, "Showed the review of ")).isOne();

            var card = card(title);
            assertThat(card).isNotNull();
            assertThat(card.get("stars").asInt()).isEqualTo(3);
            assertThat(card.get("words").asString()).isEqualTo("Holds a big cup, but the handle got hot.");
            assertThat(card.get("name").asString()).isEqualTo("Asha R.");
            var summary = read(mvc.get().uri(SHOWN).exchange()).get("summary");
            assertThat(summary.get("reviews").asInt()).isPositive();
            // sent again as it was, it stays shown
            assertThat(read(shopper.put(WRITE, form(3, title, "Holds a big cup, but the handle got hot.", "Asha R.")))
                    .get("state").asString()).isEqualTo("SHOWN");

            // the shop's answer shows under it
            answers.post(path + "/answer", Map.of("words", "Thank you, Asha. A new handle is on its way."));
            card = card(title);
            assertThat(card).isNotNull();
            assertThat(card.get("answer").asString()).isEqualTo("Thank you, Asha. A new handle is on its way.");
            assertThat(card.hasNonNull("answeredAt")).isTrue();

            // not shown, and the shopper reads why
            var hidden = answers.post(path + "/hide", Map.of("version", 2, "reason", "PERSONAL"));
            assertThat(hidden.get("state").asString()).isEqualTo("HIDDEN");
            assertThat(hidden.get("reasonWords").asString()).isEqualTo(Reviews.HideReason.PERSONAL.words());
            assertThat(card(title)).isNull();
            var mine = read(shopper.get(MINE)).get("written").get(0);
            assertThat(mine.get("state").asString()).isEqualTo("HIDDEN");
            assertThat(mine.get("reason").asString()).isEqualTo(Reviews.HideReason.PERSONAL.words());
            // changed, it waits once more
            var changed = read(shopper.put(WRITE, form(3, title, "Holds a big cup.", "Asha R.")));
            assertThat(changed.get("state").asString()).isEqualTo("WAITING");
            assertThat(changed.hasNonNull("reason")).isFalse();
            assertThat(staffReview(answers.get("/reviews"), title).get("version").asInt()).isEqualTo(3);
        });
    }

    @Test
    void aReviewHasUpToFourPhotosAndATakenOneGoes() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            var shopper = received(mug);
            assertThat(refused(shopper.photo(photo(600, 600)), "review"))
                    .isEqualTo("Please send your review first, then add photos to it.");
            var title = title();
            read(shopper.put(WRITE, form(5, title, "", "Asha R.")));
            var answers = Admin.owner(mvc, json, jdbc).with(Role.ANSWERS);
            long id = staffReview(answers.get("/reviews"), title).get("id").asLong();
            answers.post("/reviews/" + id + "/show", Map.of("version", 1));

            // a photo makes it wait again
            var one = read(shopper.photo(photo(600, 600)));
            assertThat(one.get("state").asString()).isEqualTo("WAITING");
            assertThat(one.get("photos")).hasSize(1);
            var first = one.get("photos").get(0);
            assertThat(Admin.each(first.get("widths")).map(JsonNode::asInt)).containsExactly(320, 480, 600);
            assertThat(first.get("alt").asString()).isEqualTo("Photo by Asha R.");
            var firstId = UUID.fromString(first.get("id").asString());
            assertThat(folder(firstId)).isDirectory();

            // only photos, and none larger than a phone's camera makes
            var words = shopper.send(mvc.post().uri(WRITE + "/photos").contentType(MediaType.TEXT_PLAIN).content("hi"));
            assertThat(words).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
            assertThat(refused(shopper.photo(photo(Reviews.PHOTO_SIDE + 1, 600)), "file"))
                    .isEqualTo("This photo is too large: at most 2560 pixels on its longest side.");
            assertThat(refused(shopper.photo(photo(500, 600)), "file")).contains("too small");

            for (int i = 2; i <= Reviews.MOST_PHOTOS; i++) {
                assertThat(read(shopper.photo(photo(600, 800))).get("photos")).hasSize(i);
            }
            assertThat(refused(shopper.photo(photo(600, 600)), "file")).isEqualTo("A review has at most 4 photos.");

            // taken away, and twice: its files go within the hour
            var three = read(shopper.delete(WRITE + "/photos/" + firstId));
            assertThat(three.get("photos")).hasSize(3);
            assertThat(read(shopper.delete(WRITE + "/photos/" + firstId)).get("photos")).hasSize(3);
            assertThat(reviews.tidy()).isPositive();
            assertThat(folder(firstId)).doesNotExist();
            assertThat(jdbc.sql("select count(*) from media where id = :id").param("id", firstId).query(Long.class)
                    .single()).isZero();

            // shown with the review, as everybody sees it
            long version = answers.get("/reviews/" + id).get("version").asLong();
            answers.post("/reviews/" + id + "/show", Map.of("version", version));
            var card = card(title);
            assertThat(card).isNotNull();
            assertThat(card.get("photos")).hasSize(3);

            // a deleted review takes its photos with it
            var left = Admin.each(three.get("photos")).map(p -> UUID.fromString(p.get("id").asString())).toList();
            var after = read(shopper.delete(WRITE));
            assertThat(after.get("written")).isEmpty();
            assertThat(Admin.each(after.get("toWrite")).map(p -> p.get("slug").asString())).containsExactly(MUG);
            assertThat(read(shopper.delete(WRITE)).get("written")).isEmpty();
            assertThat(card(title)).isNull();
            assertThat(reviews.tidy()).isGreaterThanOrEqualTo(3);
            left.forEach(p -> assertThat(folder(p)).doesNotExist());
        });
    }

    @Test
    void anAccountAddsTwelvePhotosAnHourAtMost() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            var shopper = received(mug);
            read(shopper.put(WRITE, form(5, title(), "", "Asha R.")));
            long hour = clock.instant().getEpochSecond() / 3600;
            var kept = new ArrayList<String>();
            for (int i = 0; i < Reviews.PHOTOS_AN_HOUR; i++) {
                if (kept.size() == Reviews.MOST_PHOTOS) {
                    kept.forEach(p -> read(shopper.delete(WRITE + "/photos/" + p)));
                    kept.clear();
                }
                var photos = read(shopper.photo(photo(600, 600))).get("photos");
                kept.add(photos.get(photos.size() - 1).get("id").asString());
            }
            read(shopper.delete(WRITE + "/photos/" + kept.getFirst()));
            var more = shopper.photo(photo(600, 600));
            // a new hour started while the photos went: the count began again
            assumeTrue(clock.instant().getEpochSecond() / 3600 == hour);
            assertThat(refused(more, "file")).isEqualTo("You added 12 photos in this hour. Please add more later.");
            reviews.tidy();
        });
    }

    @Test
    void aDeletedAccountTakesItsReviewsAndTheirPhotosWithIt() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            var phone = phone();
            var shopper = received(mug, phone);
            var title = title();
            read(shopper.put(WRITE, form(2, title, "The colour came off.", "Asha R.")));
            var photo = read(shopper.photo(photo(600, 600))).get("photos").get(0).get("id").asString();
            var answers = Admin.owner(mvc, json, jdbc).with(Role.ANSWERS);
            long id = staffReview(answers.get("/reviews"), title).get("id").asLong();
            answers.post("/reviews/" + id + "/show", Map.of("version", 2));
            assertThat(card(title)).isNotNull();

            // the copy of their data has it, with how many photos
            var data = read(shopper.get("/api/shop/account/data")).get("reviews");
            assertThat(data).hasSize(1);
            assertThat(data.get(0).get("title").asString()).isEqualTo(title);
            assertThat(data.get(0).get("stars").asInt()).isEqualTo(2);
            assertThat(data.get(0).get("state").asString()).isEqualTo("SHOWN");
            assertThat(data.get(0).get("photos").asInt()).isOne();

            read(shopper.post("/api/shop/account/delete/code", Map.of()));
            read(shopper.post("/api/shop/account/delete", Map.of("code", newest(SIGN_IN_CODE, phone))));
            assertThat(jdbc.sql("select count(*) from review where id = :id").param("id", id).query(Long.class)
                    .single()).isZero();
            assertThat(card(title)).isNull();
            assertThat(answers.send(HttpMethod.GET, "/reviews/" + id, null)).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(reviews.tidy()).isPositive();
            assertThat(folder(UUID.fromString(photo))).doesNotExist();
        });
    }

    // ----

    /** A shopper, signed in, whose order with the product was delivered. */
    private Browser received(long variant) {
        return received(variant, phone());
    }

    private Browser received(long variant, String phone) {
        var shopper = new Browser();
        shopper.add(variant, 1);
        deliver(shopper.buy(phone));
        return shopper;
    }

    /** Packed, handed to the courier, out and delivered. */
    private void deliver(String number) {
        var packer = Admin.owner(mvc, json, jdbc).with(Role.PACKING);
        var path = "/orders/" + number;
        packer.post(path + "/packed", Map.of());
        packer.post(path + "/shipped", Map.of("courier", "Delhivery", "tracking",
                "DL" + ThreadLocalRandom.current().nextInt(10_000_000, 99_999_999)));
        packer.post(path + "/out", Map.of());
        packer.post(path + "/delivered", Map.of());
    }

    private static Map<String, Object> form(int stars, String title, String words, String name) {
        var form = new LinkedHashMap<String, Object>();
        form.put("stars", stars);
        form.put("title", title);
        form.put("words", words);
        form.put("name", name);
        return form;
    }

    /** A title no other test writes, to find the review by. */
    private static String title() {
        return "Strong chai mug " + ThreadLocalRandom.current().nextInt(100_000, 999_999);
    }

    /** The shown review with this title, as everybody sees it, or nothing. */
    private JsonNode card(String title) {
        var page = read(mvc.get().uri(SHOWN).exchange());
        return Admin.each(page.get("reviews")).filter(r -> r.get("title").asString().equals(title)).findFirst()
                .orElse(null);
    }

    private static JsonNode staffReview(JsonNode queue, String title) {
        return Admin.each(queue.get("reviews")).filter(r -> r.get("title").asString().equals(title)).findFirst()
                .orElseThrow(() -> new AssertionError("no review " + title + " in " + queue));
    }

    private long logged(long review, String start) {
        return jdbc.sql("select count(*) from audit_log where subject = 'review' and subject_id = :id"
                + " and sentence like :start").param("id", review).param("start", start + "%").query(Long.class)
                .single();
    }

    private Path folder(UUID photo) {
        return Path.of(media).resolve(photo.toString());
    }

    /** A photo of one colour, of these many pixels, as a phone sends it. */
    private static byte[] photo(int width, int height) {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var paint = image.createGraphics();
        paint.setColor(new Color(ThreadLocalRandom.current().nextInt(0xFFFFFF)));
        paint.fillRect(0, 0, width, height);
        paint.dispose();
        var out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "jpg", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private String newest(Pattern code, String phone) {
        return texts(phone).stream().map(code::matcher).filter(Matcher::matches).findFirst().map(m -> m.group(1))
                .orElseThrow(() -> new AssertionError("No code came to " + phone + "."));
    }

    private List<String> texts(String phone) {
        var answer = mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange();
        assertThat(answer).hasStatusOk();
        return Admin.each(read(answer).get("texts")).map(t -> t.get("body").asString()).toList();
    }

    /** The message of a field that the server refused, after making sure it was refused. */
    private String refused(MvcTestResult answer, String field) {
        assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        var message = body(answer).path("fields").path(field);
        assertThat(message.isMissingNode()).as("a message for %s in %s", field, body(answer)).isFalse();
        return message.asString();
    }

    /** Runs the test, then puts back the stock of these things, and lapses what waits. */
    private void keeping(List<Long> variants, Runnable test) {
        var before = stock.left(variants);
        try {
            test.run();
        } finally {
            jdbc.sql("update orders set until = now() - interval '1 second' where status = 'waiting'").update();
            while (orders.lapse() > 0) {
                // until none waits
            }
            before.forEach(stock::set);
        }
    }

    private final class Browser {

        private final Map<String, Cookie> cookies = Collections.synchronizedMap(new LinkedHashMap<>());

        MvcTestResult send(MockMvcTester.MockMvcRequestBuilder request) {
            for (var cookie : List.copyOf(cookies.values())) {
                request = request.cookie(cookie);
            }
            var answer = request.exchange();
            for (var cookie : answer.getResponse().getCookies()) {
                if (cookie.getMaxAge() == 0) {
                    cookies.remove(cookie.getName());
                } else {
                    cookies.put(cookie.getName(), cookie);
                }
            }
            return answer;
        }

        void add(long variant, int quantity) {
            read(send(mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quantity", quantity, "key", UUID.randomUUID())))));
        }

        /** Orders what is in the cart, confirms it with the code when asked, and signs in with the number. */
        String buy(String phone) {
            var cart = read(get("/api/shop/cart"));
            var form = new LinkedHashMap<String, Object>(ADDRESS);
            form.put("key", UUID.randomUUID().toString());
            form.put("version", cart.get("version").asInt());
            form.put("total", cart.get("total").get("door").asString());
            form.put("phone", phone);
            var placed = read(post("/api/shop/orders", form));
            var number = placed.get("number").asString();
            if (!placed.get("status").asString().equals("CONFIRMED")) {
                read(post("/api/shop/orders/" + number + "/confirm", Map.of("code", newest(ORDER_CODE, phone))));
            }
            assertThat(post("/api/shop/sign-in/code", Map.of("phone", phone))).hasStatusOk();
            assertThat(post("/api/shop/sign-in", Map.of("phone", phone, "code", newest(SIGN_IN_CODE, phone))))
                    .hasStatusOk();
            return number;
        }

        MvcTestResult get(String path) {
            return send(mvc.get().uri(path));
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }

        MvcTestResult put(String path, Map<String, ?> body) {
            return send(mvc.put().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }

        MvcTestResult delete(String path) {
            return send(mvc.delete().uri(path));
        }

        /** Adds a photo to the review of the mug, as the browser sends it. */
        MvcTestResult photo(byte[] file) {
            return send(mvc.post().uri(WRITE + "/photos").contentType(MediaType.IMAGE_JPEG).content(file));
        }
    }

    /** The answer as JSON, after making sure it was not refused. */
    private JsonNode read(MvcTestResult answer) {
        assertThat(answer.getResponse().getStatus()).as("%s", text(answer)).isEqualTo(HttpStatus.OK.value());
        return body(answer);
    }

    private JsonNode body(MvcTestResult answer) {
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private static String text(MvcTestResult answer) {
        return new String(answer.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    private long variant(String slug) {
        return read(mvc.get().uri("/api/shop/products/" + slug).exchange()).get("choices").get(0).get("id").asLong();
    }
}

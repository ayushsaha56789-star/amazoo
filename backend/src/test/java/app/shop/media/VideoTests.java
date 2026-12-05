package app.shop.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import app.shop.ShopTest;
import app.shop.platform.Refused;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Needs ffmpeg. A laptop without it skips these tests, GitHub never does. */
@ShopTest
class VideoTests {

    private static final String UPRIGHT = "testsrc2=size=720x1280:rate=10:duration=";

    @Autowired
    MediaStore store;

    @Autowired
    MediaProperties properties;

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @TempDir
    Path folder;

    @BeforeEach
    void ffmpeg() {
        assumeTrue(System.getenv("CI") != null || store.canFilm());
    }

    @Test
    void aVideoIsMadeAgainWithoutSoundInTwoSizesWithItsFirstPicture() throws Exception {
        var made = add(film("phone.mp4", UPRIGHT + 11, "-f", "lavfi", "-i", "sine=duration=11", "-shortest",
                "-metadata", "location=+12.9716+077.5946/", "-metadata", "title=At home"));

        assertThat(made.video().seconds()).isEqualTo(11.0);
        assertThat(made.video().widths()).containsExactly(360, 720);
        assertThat(made.poster().width()).isEqualTo(720);
        assertThat(made.poster().height()).isEqualTo(1280);
        assertThat(store.videos(List.of(made.video().id()))).containsValue(made.video());
        for (int width : made.video().widths()) {
            var file = store.file(made.video().id(), width + ".mp4").orElseThrow();
            var seen = seen(file);
            assertThat(seen.get("streams")).singleElement().satisfies(s -> {
                assertThat(s.get("codec_name").asString()).isEqualTo("h264");
                assertThat(s.get("width").asInt()).isEqualTo(width);
                assertThat(s.get("height").asInt()).isEqualTo(width * 16 / 9);
                assertThat(s.get("pix_fmt").asString()).isEqualTo("yuv420p");
            });
            assertThat(seen.toString()).doesNotContain("077.5946", "At home");
        }
        assertThat(Files.list(properties.path()).map(p -> p.getFileName().toString())).noneMatch(n -> n.startsWith("new-"));
    }

    @Test
    void aPhoneThatStoresHowItWasHeldIsUnderstood() throws Exception {
        var flat = film("flat.mp4", "testsrc2=size=1280x720:rate=10:duration=10");
        var turned = folder.resolve("turned.mov");
        run("ffmpeg", "-v", "error", "-display_rotation", "90", "-i", flat.toString(), "-c", "copy", turned.toString());

        assertThat(add(turned).video().height()).isEqualTo(1280);
    }

    @Test
    void aVideoFromABrowserIsTakenToo() throws Exception {
        assertThat(add(film("browser.mkv", UPRIGHT + 10)).video().seconds()).isEqualTo(10.0);
    }

    @Test
    void aVeryBrightVideoIsMadeForNormalScreens() throws Exception {
        var made = add(film("bright.mp4", UPRIGHT + 10
                + ",setparams=color_trc=smpte2084:colorspace=bt2020nc:color_primaries=bt2020:range=tv"));

        var seen = seen(store.file(made.video().id(), "720.mp4").orElseThrow());
        assertThat(seen.get("streams").get(0).get("color_transfer").asString()).isEqualTo("bt709");
    }

    @Test
    void theLengthTheShapeAndTheSizeAreChecked() throws Exception {
        refused(film("short.mp4", UPRIGHT + 4), "This video is 4 seconds long. Please choose one of 10 to 30 seconds.");
        refused(film("long.mp4", UPRIGHT + 33), "This video is 33 seconds long. Please choose one of 10 to 30 seconds.");
        refused(film("flat.mp4", "testsrc2=size=1280x720:rate=10:duration=12"),
                "This video lies on its side. Please film with the phone held upright.");
        refused(film("small.mp4", "testsrc2=size=360x640:rate=10:duration=12"),
                "This video is too small: it needs at least 720 by 1280 pixels.");
    }

    @Test
    void whatIsNoVideoIsRefused() throws Exception {
        var list = "#EXTM3U\n#EXTINF:12,\nfile:///etc/passwd\n#EXT-X-ENDLIST\n";
        refused(Files.writeString(folder.resolve("list.mp4"), list), "Please choose a video: MP4, MOV or WebM.");
        refused(Files.writeString(folder.resolve("empty.mp4"), ""), "Please choose a video: MP4, MOV or WebM.");
        var sound = folder.resolve("sound.mp4");
        run("ffmpeg", "-v", "error", "-f", "lavfi", "-i", "sine=duration=12", sound.toString());
        refused(sound, "This video cannot be read. Please save it again as MP4.");
        var broken = Files.write(folder.resolve("broken.mp4"), "\0\0\0\30ftypisomthis is not a video".getBytes(StandardCharsets.ISO_8859_1));
        refused(broken, "This video cannot be read. Please save it again as MP4.");
    }

    @Test
    void everyProductWithAVideoIsShownOnceFromTheOneThatWasAskedFor() {
        var all = get("/api/shop/videos");
        assertThat(all.get("more").asBoolean()).isFalse();
        // every sample product has a film, and they fit on one page
        assertThat(slugs(all)).hasSize(12).doesNotHaveDuplicates();

        var from = get("/api/shop/videos?start=chai-mug-320-ml");
        assertThat(slugs(from)).startsWith("chai-mug-320-ml").containsExactlyInAnyOrderElementsOf(slugs(all));
        int mug = slugs(all).indexOf("chai-mug-320-ml");
        assertThat(slugs(from).subList(0, 12 - mug)).isEqualTo(slugs(all).subList(mug, 12));

        assertThat(slugs(get("/api/shop/videos?start=nothing-here"))).isEqualTo(slugs(all));
        assertThat(slugs(get("/api/shop/videos?page=1"))).isEmpty();
        for (var reel : all.get("reels")) {
            assertThat(reel.get("clip").get("caption").asString()).isNotBlank();
            assertThat(reel.get("clip").get("poster").get("alt")).isEqualTo(reel.get("clip").get("caption"));
            assertThat(reel.get("card").get("price").get("door").asString()).isNotBlank();
            assertThat(reel.get("card").get("video").asBoolean()).isTrue();
        }
    }

    @Test
    @Transactional
    void aProductPageHasItsVideosAndOneWithoutIsComplete() {
        assertThat(get("/api/shop/products/chai-mug-320-ml").get("videos")).singleElement()
                .satisfies(v -> assertThat(v.get("seconds").asInt()).isEqualTo(12));
        // every sample product has a film: the kurta's is taken away until the end of this test
        var all = slugs(get("/api/shop/videos"));
        jdbc.sql("delete from product_video where product_id = (select id from product where slug = 'cotton-kurta')").update();
        assertThat(get("/api/shop/products/cotton-kurta").get("videos")).isEmpty();
        // the videos asked for from a product without one start at the beginning
        assertThat(slugs(get("/api/shop/videos?start=cotton-kurta")))
                .isEqualTo(all.stream().filter(s -> !s.equals("cotton-kurta")).toList());
    }

    @Test
    void aVideoIsLoadedInPieces() {
        var id = get("/api/shop/videos").get("reels").get(0).get("clip").get("id").asString();
        var piece = mvc.get().uri("/media/" + id + "/360.mp4").header("Range", "bytes=0-99").exchange();
        assertThat(piece).hasStatus(HttpStatus.PARTIAL_CONTENT).hasContentType("video/mp4");
        assertThat(piece.getResponse().getHeader("Content-Range")).startsWith("bytes 0-99/");
        assertThat(piece.getResponse().getContentAsByteArray()).hasSize(100);
        assertThat(mvc.get().uri("/media/" + id + "/480.mp4")).hasStatus(HttpStatus.NOT_FOUND);
    }

    private Video.New add(Path file) throws IOException {
        try (var in = Files.newInputStream(file)) {
            return store.addVideo(in);
        }
    }

    private void refused(Path file, String why) {
        assertThatThrownBy(() -> add(file)).isInstanceOf(Refused.class).hasMessage(why);
    }

    private Path film(String name, String picture, String... more) throws Exception {
        var command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-f", "lavfi", "-i", picture));
        command.addAll(List.of(more));
        var file = folder.resolve(name);
        command.addAll(List.of("-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", file.toString()));
        run(command.toArray(String[]::new));
        return file;
    }

    private JsonNode seen(Path file) throws Exception {
        return json.readTree(run("ffprobe", "-v", "error", "-show_streams", "-show_format", "-of", "json", file.toString()));
    }

    private static String run(String... command) throws Exception {
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        var said = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor()).as(said).isZero();
        return said;
    }

    private JsonNode get(String path) {
        var answer = mvc.get().uri(path).exchange();
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private static List<String> slugs(JsonNode reels) {
        return reels.get("reels").valueStream().map(r -> r.get("card").get("slug").asString()).toList();
    }
}

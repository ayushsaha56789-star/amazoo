package app.shop.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

import javax.imageio.ImageIO;

import app.shop.ShopTest;
import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;

/** 3D models: which files the shop takes, and how it hands them out. Every row is undone after a test. */
@ShopTest
@Transactional
class ModelTests {

    private static final String BROKEN = "This 3D model cannot be read. Please export it again as a .glb file.";
    private static final String OLD = "This 3D model is of an old glTF version. Please export it again as glTF 2.0 (.glb).";
    private static final String PICTURES = "The pictures of a 3D model must be JPEG, PNG or WebP.";

    @Autowired
    MediaStore store;

    @Autowired
    MediaProperties properties;

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JdbcClient jdbc;

    @Test
    void aModelIsKeptAsItCameWithTheColoursItCanBeShownIn() throws Exception {
        var file = new ClassPathResource("sample/models/bottle.glb").getContentAsByteArray();
        var model = store.addModel(new ByteArrayInputStream(file));

        assertThat(model.bytes()).isEqualTo(file.length);
        assertThat(model.variants()).containsExactly("Teal", "Orange", "Black");
        assertThat(store.models(List.of(model.id()))).containsEntry(model.id(), model);
        assertThat(Files.readAllBytes(store.file(model.id(), "model.glb").orElseThrow())).isEqualTo(file);

        var served = mvc.get().uri("/media/" + model.id() + "/model.glb").exchange();
        assertThat(served).hasStatusOk().hasContentType("model/gltf-binary");
        assertThat(served.getResponse().getContentAsByteArray()).isEqualTo(file);
        assertThat(served.getResponse().getHeader("Cache-Control")).contains("immutable");
        // only the name the shop gave it is looked up
        for (var name : List.of("model.gltf", "scene.glb", "model.glb.webp", "320.webp")) {
            assertThat(mvc.get().uri("/media/" + model.id() + "/" + name)).as(name).hasStatus(HttpStatus.NOT_FOUND);
        }
        // a model is not a photo or a video, nor the other way round
        assertThat(store.photos(List.of(model.id()))).isEmpty();
        assertThat(store.videos(List.of(model.id()))).isEmpty();
    }

    @Test
    void theNamesOfTheColoursAreTidiedAndAModelMayHaveNone() {
        var named = add(glb("""
                {"asset": {"version": "2.0"}, "meshes": [%s],
                 "extensionsUsed": ["KHR_materials_variants"],
                 "extensions": {"KHR_materials_variants": {"variants": [{"name": " Red "}, {"name": ""}, {"name": "Red"},
                   {"name": "%s"}, {}, {"name": "Sky blue"}]}}}
                """.formatted(MESH, "x".repeat(41)), null));
        assertThat(named.variants()).containsExactly("Red", "Sky blue");

        var plain = add(glb("{\"asset\": {\"version\": \"2.0\"}, \"meshes\": [" + MESH + "]}", null));
        assertThat(plain.variants()).isEmpty();
        assertThat(jdbc.sql("select variants from media where id = :id").param("id", plain.id())
                .query((rs, n) -> rs.getArray(1).getArray()).single()).isEqualTo(new String[0]);
    }

    @Test
    void aFileThatIsNotAModelOrIsBrokenIsRefused() {
        refused("not a model".getBytes(StandardCharsets.UTF_8),
                "Please choose a 3D model in the glTF binary format: a .glb file.");
        refused(png(8, 8), "Please choose a 3D model in the glTF binary format: a .glb file.");

        var fine = glb("{\"asset\": {\"version\": \"2.0\"}, \"meshes\": [" + MESH + "]}", null);
        // glTF 1 in the header, or in the words
        refused(with(fine, 4, 1), OLD);
        refused(glb("{\"asset\": {\"version\": \"1.0\"}, \"meshes\": [" + MESH + "]}", null), OLD);
        // a length that is not the file's, cut short, or something after the end
        refused(with(fine, 8, fine.length + 4), BROKEN);
        refused(Arrays.copyOf(fine, fine.length - 4), BROKEN);
        var longer = Arrays.copyOf(fine, fine.length + 8);
        refused(with(longer, 8, longer.length), BROKEN);
        // words that are not JSON, or not an object
        refused(glb("{\"asset\": ", null), BROKEN);
        refused(glb("[1, 2, 3]", null), BROKEN);
        refused(glb("{\"asset\": {\"version\": \"2.0\"}, \"meshes\": []}", null), "This file has no 3D shape in it.");
        // a part of the binary chunk that is not there
        refused(glb("""
                {"asset": {"version": "2.0"}, "meshes": [%s], "buffers": [{"byteLength": 8}],
                 "bufferViews": [{"buffer": 0, "byteOffset": 4, "byteLength": 8}]}
                """.formatted(MESH), new byte[8]), BROKEN);
    }

    @Test
    void aModelMustHoldAllItNeedsAndNeedNoDecoder() {
        refused(glb("""
                {"asset": {"version": "2.0"}, "meshes": [%s], "buffers": [{"uri": "https://example.com/a.bin", "byteLength": 8}]}
                """.formatted(MESH), null), "This 3D model keeps some of itself in other files. Please export it as one .glb file.");
        refused(glb("""
                {"asset": {"version": "2.0"}, "meshes": [%s], "buffers": [{"byteLength": 8}, {"byteLength": 8}]}
                """.formatted(MESH), new byte[8]), "This 3D model keeps some of itself in other files. Please export it as one .glb file.");
        refused(glb("""
                {"asset": {"version": "2.0"}, "meshes": [%s], "images": [{"uri": "data:image/png;base64,AAAA"}]}
                """.formatted(MESH), null), "This 3D model keeps its pictures in other files. Please export it as one .glb file.");
        for (var compressed : List.of("KHR_draco_mesh_compression", "EXT_meshopt_compression", "KHR_texture_basisu")) {
            refused(glb("""
                    {"asset": {"version": "2.0"}, "meshes": [%s], "extensionsUsed": ["%s"], "extensionsRequired": ["%s"]}
                    """.formatted(MESH, compressed, compressed), null),
                    "This 3D model is compressed in a way the shop cannot show (" + compressed
                            + "). Please export it again without Draco, meshopt or Basis compression.");
        }
    }

    @Test
    void thePicturesOfAModelAreWhatTheySayAndNotTooLarge() {
        var small = png(64, 32);
        assertThat(add(withPicture(small, "image/png")).variants()).isEmpty();

        refused(withPicture(png(4097, 2), "image/png"), "A picture in this 3D model is too large: at most 4096 pixels on a side.");
        refused(withPicture(small, "image/gif"), PICTURES);
        // a PNG that says it is a JPEG, and bytes that are no picture at all
        refused(withPicture(small, "image/jpeg"), PICTURES);
        refused(withPicture(new byte[64], "image/png"), PICTURES);
    }

    @Test
    void aModelOfMoreThan25MegabytesIsRefusedAndNothingIsLeftBehind() throws IOException {
        long before = rows();
        var huge = new byte[(int) Models.LARGEST + 1];
        assertThatThrownBy(() -> store.addModel(new ByteArrayInputStream(huge))).isInstanceOf(Refused.class)
                .hasMessage("This 3D model is too large: at most 25 MB.");
        refused(with(glb("{\"asset\": {\"version\": \"2.0\"}, \"meshes\": [" + MESH + "]}", null), 4, 1), OLD);
        assertThat(rows()).isEqualTo(before);
        try (var left = Files.list(properties.path())) {
            assertThat(left.map(p -> p.getFileName().toString())).noneMatch(n -> n.startsWith("new-"));
        }
    }

    /** One triangle with no picture. */
    private static final String MESH = """
            {"primitives": [{"attributes": {"POSITION": 0}}]}""";

    private Model add(byte[] file) {
        return store.addModel(new ByteArrayInputStream(file));
    }

    private void refused(byte[] file, String why) {
        assertThatThrownBy(() -> add(file)).isInstanceOf(Refused.class).hasMessage(why)
                .satisfies(e -> assertThat(((Refused) e).field()).isEqualTo("file"));
    }

    private long rows() {
        return jdbc.sql("select count(*) from media where kind = 'model'").query(Long.class).single();
    }

    /** A model whose only picture is these bytes, said to be of this kind. */
    private static byte[] withPicture(byte[] picture, String kind) {
        return glb("""
                {"asset": {"version": "2.0"}, "meshes": [%s], "buffers": [{"byteLength": %d}],
                 "bufferViews": [{"buffer": 0, "byteLength": %d}], "images": [{"bufferView": 0, "mimeType": "%s"}]}
                """.formatted(MESH, picture.length, picture.length, kind), picture);
    }

    /** A glTF binary file of these words and, if any, this binary chunk, each padded to 4 bytes as the format says. */
    static byte[] glb(String words, byte @Nullable [] binary) {
        var text = words.strip().getBytes(StandardCharsets.UTF_8);
        int textLength = (text.length + 3) / 4 * 4;
        int binLength = binary == null ? 0 : (binary.length + 3) / 4 * 4;
        int length = 12 + 8 + textLength + (binary == null ? 0 : 8 + binLength);
        var b = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46546C67).putInt(2).putInt(length);
        b.putInt(textLength).putInt(0x4E4F534A).put(text);
        for (int i = text.length; i < textLength; i++) {
            b.put((byte) ' ');
        }
        if (binary != null) {
            b.putInt(binLength).putInt(0x004E4942).put(binary);
        }
        return b.array();
    }

    /** The file with the 4 bytes at "at" changed to this number. */
    private static byte[] with(byte[] file, int at, int value) {
        var changed = file.clone();
        ByteBuffer.wrap(changed).order(ByteOrder.LITTLE_ENDIAN).putInt(at, value);
        return changed;
    }

    private static byte[] png(int width, int height) {
        var out = new ByteArrayOutputStream();
        try {
            ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }
}

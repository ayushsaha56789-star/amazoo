package app.shop.media;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import javax.imageio.ImageIO;

import app.shop.platform.Refused;

import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks an uploaded 3D model: one glTF 2.0 binary file (.glb) that any phone's browser can show as it is. All it
 * needs is inside the file (nothing is fetched from another address), it uses only what the shop's 3D viewer reads
 * without a decoder from another website, and its pictures are JPEG, PNG or WebP of at most 4096 pixels on a side, as
 * many phones cannot show larger ones. Unlike a photo the file is not made again: it is kept as it came, and only ever
 * handed out as a model, which a browser draws and never runs.
 */
@Component
class Models {

    static final long LARGEST = 25L * 1024 * 1024;

    private static final int MAGIC = 0x46546C67; // "glTF"
    private static final int JSON = 0x4E4F534A;
    private static final int BIN = 0x004E4942;
    private static final int LARGEST_PICTURE = 4096;
    /** What three.js reads by itself. Draco, meshopt and Basis need a decoder that the shop does not load. */
    private static final Set<String> EXTENSIONS = Set.of("KHR_materials_variants", "KHR_texture_transform",
            "KHR_materials_clearcoat", "KHR_materials_sheen", "KHR_materials_transmission", "KHR_materials_volume",
            "KHR_materials_ior", "KHR_materials_specular", "KHR_materials_emissive_strength",
            "KHR_materials_iridescence", "KHR_materials_anisotropy", "KHR_materials_dispersion", "KHR_materials_unlit",
            "KHR_mesh_quantization", "KHR_lights_punctual", "EXT_mesh_gpu_instancing", "EXT_texture_webp");
    private static final Set<String> PICTURES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final String BROKEN = "This 3D model cannot be read. Please export it again as a .glb file.";

    private final JsonMapper json;

    Models(JsonMapper json) {
        this.json = json;
    }

    /** The names of the variants the model can be shown in (its colours), in the model's order. */
    List<String> check(byte[] file) {
        if (file.length > LARGEST) {
            throw refused("This 3D model is too large: at most 25 MB.");
        }
        var b = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        if (file.length < 20 || b.getInt(0) != MAGIC) {
            throw refused("Please choose a 3D model in the glTF binary format: a .glb file.");
        }
        if (b.getInt(4) != 2) {
            throw refused("This 3D model is of an old glTF version. Please export it again as glTF 2.0 (.glb).");
        }
        if (Integer.toUnsignedLong(b.getInt(8)) != file.length) {
            throw refused(BROKEN);
        }
        long text = Integer.toUnsignedLong(b.getInt(12));
        if (b.getInt(16) != JSON || 20 + text > file.length) {
            throw refused(BROKEN);
        }
        // then at most the one binary chunk, and nothing after it
        int bin = 20 + (int) text;
        long binLength = 0;
        if (bin < file.length) {
            if (bin + 8 > file.length || b.getInt(bin + 4) != BIN
                    || bin + 8 + Integer.toUnsignedLong(b.getInt(bin)) != file.length) {
                throw refused(BROKEN);
            }
            binLength = Integer.toUnsignedLong(b.getInt(bin));
            bin += 8;
        }
        JsonNode root;
        try {
            root = json.readTree(new String(file, 20, (int) text, StandardCharsets.UTF_8));
        } catch (JacksonException e) {
            throw refused(BROKEN);
        }
        if (!root.isObject()) {
            throw refused(BROKEN);
        }
        if (!root.path("asset").path("version").asString("").startsWith("2.")) {
            throw refused("This 3D model is of an old glTF version. Please export it again as glTF 2.0 (.glb).");
        }
        for (var name : List.of("extensionsUsed", "extensionsRequired")) {
            for (var used : root.path(name)) {
                if (!EXTENSIONS.contains(used.asString(""))) {
                    throw refused("This 3D model is compressed in a way the shop cannot show (" + used.asString("")
                            + "). Please export it again without Draco, meshopt or Basis compression.");
                }
            }
        }
        if (root.path("meshes").isEmpty()) {
            throw refused("This file has no 3D shape in it.");
        }
        var buffers = root.path("buffers");
        if (buffers.size() > 1 || (buffers.size() == 1 && (buffers.get(0).has("uri")
                || buffers.get(0).path("byteLength").asLong(-1) > binLength))) {
            throw refused("This 3D model keeps some of itself in other files. Please export it as one .glb file.");
        }
        var views = root.path("bufferViews");
        for (var view : views) {
            long from = view.path("byteOffset").asLong(0), length = view.path("byteLength").asLong(-1);
            if (view.path("buffer").asInt(-1) != 0 || from < 0 || length < 0 || from + length > binLength) {
                throw refused(BROKEN);
            }
        }
        for (var image : root.path("images")) {
            if (image.has("uri")) {
                throw refused("This 3D model keeps its pictures in other files. Please export it as one .glb file.");
            }
            var kind = image.path("mimeType").asString("");
            var view = views.get(image.path("bufferView").asInt(-1));
            if (!PICTURES.contains(kind) || view == null) {
                throw refused("The pictures of a 3D model must be JPEG, PNG or WebP.");
            }
            int from = bin + view.path("byteOffset").asInt(0);
            picture(file, from, view.path("byteLength").asInt(0), kind);
        }
        var variants = new ArrayList<String>();
        for (var variant : root.path("extensions").path("KHR_materials_variants").path("variants")) {
            var name = variant.path("name").asString("").strip();
            if (!name.isEmpty() && name.length() <= 40 && !variants.contains(name)) {
                variants.add(name);
            }
        }
        return variants;
    }

    /** A picture inside the model: what it says it is, and not larger than a phone can show. */
    private static void picture(byte[] file, int from, int length, String kind) {
        try (var in = ImageIO.createImageInputStream(new ByteArrayInputStream(file, from, length))) {
            var readers = ImageIO.getImageReaders(in);
            while (readers.hasNext()) {
                var reader = readers.next();
                if (!Set.of(reader.getOriginatingProvider().getMIMETypes()).contains(kind)) {
                    continue;
                }
                try {
                    reader.setInput(in, true, true);
                    if (Math.max(reader.getWidth(0), reader.getHeight(0)) > LARGEST_PICTURE) {
                        throw refused("A picture in this 3D model is too large: at most 4096 pixels on a side.");
                    }
                    return;
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException | IllegalArgumentException | IndexOutOfBoundsException e) {
            throw refused(BROKEN);
        }
        throw refused("The pictures of a 3D model must be JPEG, PNG or WebP.");
    }

    private static Refused refused(String message) {
        return new Refused("file", message);
    }
}

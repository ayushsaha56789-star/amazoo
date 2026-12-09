package app.shop.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The model on the server's own processor. The last tests need the model itself, which infra/local/start.mjs fetches
 * into .local/meaning on a laptop; where it is not, as in the checks on GitHub, they are skipped.
 */
class ModelSenseTests {

    static final Path FOLDER = Path.of("../.local/meaning");

    @Test
    void theModelIsOneVersionWithASizeAndASumForEachFile() throws IOException {
        var files = ModelSense.File.all();
        assertThat(files).extracting(ModelSense.File::name).containsExactly("model.safetensors", "tokenizer.json");
        assertThat(files).allSatisfy(f -> assertThat(f.from())
                .startsWith("https://huggingface.co/intfloat/multilingual-e5-small/resolve/614241f622f53c4eeff9890bdc4f31cfecc418b3/"));
    }

    @Test
    void aFileIsUsedOnlyWhenItIsTheOneItShouldBe(@TempDir Path folder) throws IOException {
        // the SHA-256 sum of "abc"
        var file = new ModelSense.File("x.bin", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", 3,
                "https://example.com/x.bin");
        assertThatThrownBy(() -> file.check(folder)).hasMessage("x.bin is missing");
        Files.writeString(folder.resolve("x.bin"), "abcd");
        assertThatThrownBy(() -> file.check(folder)).hasMessage("x.bin has 4 bytes, and not 3");
        Files.writeString(folder.resolve("x.bin"), "abd");
        assertThatThrownBy(() -> file.check(folder)).hasMessageContaining("SHA-256");
        Files.writeString(folder.resolve("x.bin"), "abc");
        file.check(folder);
    }

    @Test
    void withoutTheRightModelTheSearchReadsTheWords(@TempDir Path folder) throws IOException {
        var said = new ArrayList<Object>();
        assertThat(new ModelSense(new MeaningProperties(null), said::add).load()).isFalse();
        var empty = new ModelSense(new MeaningProperties(folder.toString()), said::add);
        assertThat(empty.load()).isFalse();
        assertThat(empty.ready()).isFalse();
        Files.writeString(folder.resolve("model.safetensors"), "not a model");
        Files.writeString(folder.resolve("tokenizer.json"), "{}");
        var other = new ModelSense(new MeaningProperties(folder.toString()), said::add);
        assertThat(other.load()).isFalse();
        assertThat(other.ready()).isFalse();
        assertThat(said).isEmpty();
    }

    @Test
    void aFileThatIsNotTheModelIsNotRead(@TempDir Path folder) throws IOException {
        assertThat(read(folder, "not a model".getBytes(StandardCharsets.UTF_8))).hasMessage("the model is not a safetensors file");
        assertThat(read(folder, safetensors("{\"embeddings.word_embeddings.weight\":{\"dtype\":\"F32\",\"shape\":[2,3],\"data_offsets\":[0,24]}}", 24)))
                .hasMessage("embeddings.word_embeddings.weight has the shape [2, 3] and not [2, 384]");
        assertThat(read(folder, safetensors("{\"embeddings.word_embeddings.weight\":{\"dtype\":\"F16\",\"shape\":[2,384],\"data_offsets\":[0,1536]}}", 1536)))
                .hasMessage("embeddings.word_embeddings.weight holds F16 and not F32");
        assertThat(read(folder, safetensors("{\"embeddings.word_embeddings.weight\":{\"dtype\":\"F32\",\"shape\":[2,384],\"data_offsets\":[0,3000]}}", 3072)))
                .hasMessage("embeddings.word_embeddings.weight does not lie where the list says");
        assertThat(read(folder, safetensors("{\"embeddings.word_embeddings.weight\":{\"dtype\":\"F32\",\"shape\":[2,384],\"data_offsets\":[0,3072]}}", 3072)))
                .hasMessage("the model has no embeddings.position_embeddings.weight");
    }

    /** Each in a file of its own, as Windows keeps a file that was read until nothing uses it anymore. */
    static IOException read(Path folder, byte[] bytes) throws IOException {
        var file = Files.createTempFile(folder, "model", ".safetensors");
        Files.write(file, bytes);
        try {
            Encoder.read(file);
        } catch (IOException e) {
            return e;
        }
        throw new AssertionError("the model was read");
    }

    @Test
    void theGeluOfTheModelIsTheOneByTheErrorFunction() {
        assertThat(Encoder.erf(0)).isCloseTo(0, within(1e-7));
        assertThat(Encoder.erf(0.5)).isCloseTo(0.5204998778, within(2e-7));
        assertThat(Encoder.erf(1)).isCloseTo(0.8427007929, within(2e-7));
        assertThat(Encoder.erf(-2)).isCloseTo(-0.9953222650, within(2e-7));
        assertThat(Encoder.gelu(1)).isCloseTo(0.8413447f, within(1e-6f));
        assertThat(Encoder.gelu(-1)).isCloseTo(-0.1586553f, within(1e-6f));
    }

    @Test
    void theRealModelReadsHindiAndEnglishAlike() {
        assumeTrue(Files.isRegularFile(FOLDER.resolve("model.safetensors")), "the model is fetched by infra/local/start.mjs");
        var said = new ArrayList<Object>();
        var sense = new ModelSense(new MeaningProperties(FOLDER.toString()), said::add);
        assertThat(sense.load()).isTrue();
        assertThat(said).containsExactly(new Sense.Ready());
        var products = sense.passages(List.of(
                "Steel bottle, 750 ml. Water bottle. Kitchen. A steel bottle that keeps water cold or hot and fits a bicycle or a car",
                "Wide umbrella, one-hand open. Umbrella. Carry. A wide umbrella that opens and closes with one hand and covers two people",
                "Chai mug, 320 ml. Mug. Kitchen. A stoneware mug that holds two small cups of chai"));
        assertThat(products).allSatisfy(p -> assertThat(dot(p, p)).isCloseTo(1.0, within(1e-4)));
        var searches = List.of(List.of("पानी की बोतल", "water bottle"), List.of("छाता", "umbrella"), List.of("चाय का कप", "tea cup"));
        for (int i = 0; i < searches.size(); i++) {
            for (var words : searches.get(i)) {
                var question = sense.question(words);
                int closest = 0;
                for (int k = 1; k < products.size(); k++) {
                    if (dot(question, products.get(k)) > dot(question, products.get(closest))) {
                        closest = k;
                    }
                }
                assertThat(closest).as(words).isEqualTo(i);
            }
        }
    }

    static byte[] safetensors(String list, int data) {
        var json = list.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(8 + json.length + data).order(ByteOrder.LITTLE_ENDIAN).putLong(json.length).put(json).array();
    }

    static double dot(float[] a, float[] b) {
        double sum = 0;
        for (int k = 0; k < a.length; k++) {
            sum += a[k] * b[k];
        }
        return sum;
    }
}

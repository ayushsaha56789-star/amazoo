package app.shop.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;

import org.junit.jupiter.api.Test;

/**
 * The pieces of words the model reads. These tests need the model's own list of pieces, which infra/local/start.mjs
 * fetches into .local/meaning on a laptop; where it is not, as in the checks on GitHub, they are skipped.
 */
class PiecesTests {

    static final Path TOKENIZER = Path.of("../.local/meaning/tokenizer.json");

    static Pieces pieces() throws IOException {
        assumeTrue(Files.isRegularFile(TOKENIZER), "the model is fetched by infra/local/start.mjs");
        return Pieces.read(TOKENIZER);
    }

    /** As the tokenizers of Hugging Face, which the model was taught with, cut them (version 0.23.3). */
    @Test
    void thePiecesAreThoseTheModelWasTaughtWith() throws IOException {
        var pieces = pieces();
        var cases = new LinkedHashMap<String, int[]>();
        cases.put("Hello world", new int[] {0, 35378, 8999, 2});
        cases.put("पानी की बोतल", new int[] {0, 24261, 471, 25776, 996, 1471, 2});
        cases.put("laal chhatariya", new int[] {0, 21, 289, 3863, 82448, 9375, 2});
        cases.put("  leading and   many   spaces  ", new int[] {0, 105207, 136, 5941, 32628, 7, 6, 2});
        // letters and their accents apart, letters of full width, emoji with a skin tone and a family of three
        cases.put("Café déjà", new int[] {0, 61427, 15154, 2});
        cases.put("ＦＵＬＬＷＩＤＴＨ ｶﾀｶﾅ ｱｲｳ",
                new int[] {0, 167765, 1456, 7146, 23415, 6, 10045, 10793, 10045, 17456, 6, 96718, 19451, 2});
        cases.put("😀 emoji 👍🏽 family 👨‍👩‍👧",
                new int[] {0, 21119, 28, 121505, 6, 118280, 245164, 14449, 6, 244314, 6, 244785, 6, 245719, 2});
        // characters the model does not know become one piece for all of them together
        cases.put("𠀀𠀁 rare 𠀀", new int[] {0, 6, 3, 41207, 6, 3, 2});
        cases.forEach((text, ids) -> assertThat(pieces.of(text, 512)).as(text).containsExactly(ids));
    }

    @Test
    void aLongTextIsCut() throws IOException {
        var ids = pieces().of("word ".repeat(2_000), 64);
        assertThat(ids).hasSize(64);
        assertThat(ids[0]).isEqualTo(Pieces.START);
        assertThat(ids[63]).isEqualTo(Pieces.END);
    }
}

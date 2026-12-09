package app.shop.search;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Cuts a text into the pieces the model knows, as the model's own file tokenizer.json says, and as the "tokenizers" of
 * Hugging Face, which read the same file, do it: the characters made plain by the table in the file (that of
 * SentencePiece's "nmt_nfkc"), each run of spaces made one, a "▁" in front of every word, and then, word by word, the
 * pieces whose scores together are best (a "unigram" model). It does only what this one file asks for, and refuses a
 * file that asks for more.
 */
final class Pieces {

    static final int START = 0;
    static final int PAD = 1;
    static final int END = 2;
    static final int UNKNOWN = 3;
    private static final char SPACE = '▁';
    /** A character that is no piece costs this much more than the least likely piece, as in "tokenizers". */
    private static final double UNKNOWN_COST = 10.0;
    private static final Pattern SPACES = Pattern.compile(" {2,}");
    /** More characters than this never fit into the pieces the model reads, so the rest is not looked at. */
    private static final int MOST_CHARACTERS = 4_000;

    private final Plain plain;
    private final Vocabulary vocabulary;

    private Pieces(Plain plain, Vocabulary vocabulary) {
        this.plain = plain;
        this.vocabulary = vocabulary;
    }

    /** The pieces of a text, with the model's start and end around them, at most this many in all. */
    int[] of(String text, int most) {
        int read = text.length() <= MOST_CHARACTERS ? text.length()
                : Character.isHighSurrogate(text.charAt(MOST_CHARACTERS - 1)) ? MOST_CHARACTERS - 1 : MOST_CHARACTERS;
        var words = SPACES.matcher(plain.of(text.substring(0, read))).replaceAll(" ").replace(' ', SPACE);
        if (words.isEmpty() || words.charAt(0) != SPACE) {
            words = SPACE + words;
        }
        var pieces = new ArrayList<Integer>();
        pieces.add(START);
        // each word starts with its "▁"
        for (int from = 0, i = 1; i <= words.length(); i++) {
            if (i == words.length() || words.charAt(i) == SPACE) {
                word(words.substring(from, i), pieces);
                from = i;
            }
        }
        var cut = pieces.subList(0, Math.min(pieces.size(), most - 1));
        var all = new int[cut.size() + 1];
        for (int i = 0; i < cut.size(); i++) {
            all[i] = cut.get(i);
        }
        all[cut.size()] = END;
        return all;
    }

    /**
     * The best way to cut one word, found from its start to its end: for each place in it, the best score of the pieces
     * up to there. A character that no piece covers is unknown, and unknown characters next to each other are one.
     */
    private void word(String word, List<Integer> pieces) {
        int n = word.length();
        var best = new double[n + 1];
        var from = new int[n + 1];
        var piece = new int[n + 1];
        Arrays.fill(from, -1);
        for (int start = 0, next; start < n; start = next) {
            next = start + Character.charCount(word.codePointAt(start));
            boolean single = false;
            int stop = Math.min(n, start + vocabulary.longest);
            for (int end = next; end <= stop; end = end < n ? end + Character.charCount(word.codePointAt(end)) : n + 1) {
                int id = vocabulary.id(word, start, end);
                if (id < 0) {
                    continue;
                }
                double score = best[start] + vocabulary.scores[id];
                if (from[end] < 0 || score > best[end]) {
                    best[end] = score;
                    from[end] = start;
                    piece[end] = id;
                }
                single |= end == next;
            }
            if (!single) {
                double score = best[start] + vocabulary.unknown;
                if (from[next] < 0 || score > best[next]) {
                    best[next] = score;
                    from[next] = start;
                    piece[next] = UNKNOWN;
                }
            }
        }
        var backwards = new ArrayList<Integer>();
        for (int end = n; end > 0; end = from[end]) {
            if (piece[end] != UNKNOWN || backwards.isEmpty() || backwards.getLast() != UNKNOWN) {
                backwards.add(piece[end]);
            }
        }
        pieces.addAll(backwards.reversed());
    }

    /** Reads tokenizer.json. */
    static Pieces read(Path file) throws IOException {
        // each part is read on its own, in the middle of the file
        var mapper = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
        @Nullable JsonNode normalizer = null;
        @Nullable JsonNode words = null;
        @Nullable JsonNode around = null;
        @Nullable Vocabulary vocabulary = null;
        try (var parser = mapper.createParser(file)) {
            expect(parser, JsonToken.START_OBJECT);
            while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
                var name = parser.currentName();
                parser.nextToken();
                switch (name) {
                    case "normalizer" -> normalizer = mapper.readTree(parser);
                    case "pre_tokenizer" -> words = mapper.readTree(parser);
                    case "post_processor" -> around = mapper.readTree(parser);
                    case "model" -> vocabulary = model(parser);
                    default -> parser.skipChildren();
                }
            }
        } catch (RuntimeException e) {
            throw new IOException("tokenizer.json cannot be read: " + e.getMessage(), e);
        }
        if (normalizer == null || words == null || around == null || vocabulary == null) {
            throw new IOException("tokenizer.json lacks a part");
        }
        var steps = normalizer.path("normalizers");
        check(normalizer.path("type").asString().equals("Sequence") && steps.size() == 2
                && steps.get(0).path("type").asString().equals("Precompiled")
                && steps.get(1).path("type").asString().equals("Replace")
                && steps.get(1).path("pattern").path("Regex").asString().equals(" {2,}")
                && steps.get(1).path("content").asString().equals(" "), "its characters are made plain otherwise");
        check(words.path("type").asString().equals("Metaspace") && words.path("replacement").asString().equals("▁")
                && !words.path("prepend_scheme").asString("always").equals("never")
                && words.path("add_prefix_space").asBoolean(true) && words.path("split").asBoolean(true),
                "its words are found otherwise");
        check(around.path("type").asString().equals("TemplateProcessing")
                && around.path("special_tokens").path("<s>").path("ids").path(0).asInt(-1) == START
                && around.path("special_tokens").path("</s>").path("ids").path(0).asInt(-1) == END,
                "it starts and ends otherwise");
        var plain = Plain.of(Base64.getDecoder().decode(steps.get(0).path("precompiled_charsmap").asString()));
        return new Pieces(plain, vocabulary);
    }

    /** The unigram model: its pieces with their scores, in the order of their numbers. */
    private static Vocabulary model(JsonParser parser) throws IOException {
        expect(parser, JsonToken.START_OBJECT);
        String type = "";
        int unknown = -1;
        boolean bytes = false;
        @Nullable Vocabulary vocabulary = null;
        while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
            var name = parser.currentName();
            var token = parser.nextToken();
            switch (name) {
                case "type" -> type = parser.getString();
                case "unk_id" -> unknown = token == JsonToken.VALUE_NUMBER_INT ? parser.getIntValue() : -1;
                case "byte_fallback" -> bytes = token == JsonToken.VALUE_TRUE;
                case "vocab" -> vocabulary = Vocabulary.read(parser);
                default -> parser.skipChildren();
            }
        }
        check(type.equals("Unigram") && unknown == UNKNOWN && !bytes && vocabulary != null, "its model is another one");
        return vocabulary;
    }

    private static void expect(JsonParser parser, JsonToken token) throws IOException {
        if (parser.currentToken() != token && parser.nextToken() != token) {
            throw new IOException("tokenizer.json has " + parser.currentToken() + " where " + token + " belongs");
        }
    }

    private static void check(boolean holds, String why) throws IOException {
        if (!holds) {
            throw new IOException("tokenizer.json is not the one this program reads: " + why);
        }
    }

    /**
     * The pieces, in a table of their own: a quarter of a million of them, without a Java object for each number. The
     * special pieces, such as "<s>", are never part of a text.
     */
    private static final class Vocabulary {

        private final String[] keys;
        private final int[] ids;
        private final double[] scores;
        private final int longest;
        private final double unknown;

        private Vocabulary(List<String> pieces, double[] scores) {
            int size = Integer.highestOneBit(Math.max(pieces.size(), 1) * 2) * 2;
            this.keys = new String[size];
            this.ids = new int[size];
            this.scores = scores;
            int longest = 1;
            double least = 0;
            for (int id = 0; id < pieces.size(); id++) {
                var piece = pieces.get(id);
                least = Math.min(least, scores[id]);
                if (id <= UNKNOWN || piece.equals("<mask>") || piece.isEmpty()) {
                    continue;
                }
                longest = Math.max(longest, piece.length());
                int at = piece.hashCode() & (size - 1);
                while (keys[at] != null) {
                    at = (at + 1) & (size - 1);
                }
                keys[at] = piece;
                ids[at] = id;
            }
            this.longest = longest;
            this.unknown = least - UNKNOWN_COST;
        }

        /** The number of the piece that is text[start, end), or -1. */
        int id(String text, int start, int end) {
            int length = end - start;
            int hash = 0;
            for (int i = start; i < end; i++) {
                hash = 31 * hash + text.charAt(i);
            }
            for (int at = hash & (keys.length - 1); keys[at] != null; at = (at + 1) & (keys.length - 1)) {
                var key = keys[at];
                if (key.length() == length && key.regionMatches(0, text, start, length)) {
                    return ids[at];
                }
            }
            return -1;
        }

        static Vocabulary read(JsonParser parser) throws IOException {
            expect(parser, JsonToken.START_ARRAY);
            var pieces = new ArrayList<String>(250_100);
            var scores = new double[250_100];
            while (parser.nextToken() == JsonToken.START_ARRAY) {
                parser.nextToken();
                var piece = parser.getString();
                parser.nextToken();
                double score = parser.getDoubleValue();
                if (parser.nextToken() != JsonToken.END_ARRAY) {
                    throw new IOException("a piece of tokenizer.json has more than its score");
                }
                if (pieces.size() == scores.length) {
                    scores = Arrays.copyOf(scores, scores.length * 2);
                }
                scores[pieces.size()] = score;
                pieces.add(piece);
            }
            return new Vocabulary(pieces, Arrays.copyOf(scores, pieces.size()));
        }
    }

    /**
     * The table that makes characters plain: a "double array" of darts-clone, from bytes of a text to the text they
     * become, read as "tokenizers" reads it. Like "tokenizers" it is used on each whole letter with its marks (a
     * "grapheme") shorter than 6 bytes, and otherwise on each character, and the first and shortest rule that fits
     * counts.
     */
    private static final class Plain {

        private final int[] units;
        private final byte[] texts;

        private Plain(int[] units, byte[] texts) {
            this.units = units;
            this.texts = texts;
        }

        static Plain of(byte[] table) throws IOException {
            var buffer = ByteBuffer.wrap(table).order(ByteOrder.LITTLE_ENDIAN);
            int size = table.length >= 4 ? buffer.getInt() : -1;
            if (size <= 0 || size % 4 != 0 || size > table.length - 4) {
                throw new IOException("the table of plain characters in tokenizer.json is broken");
            }
            var units = new int[size / 4];
            for (int i = 0; i < units.length; i++) {
                units[i] = buffer.getInt();
            }
            return new Plain(units, Arrays.copyOfRange(table, 4 + size, table.length));
        }

        String of(String text) {
            var plain = new StringBuilder(text.length());
            var letters = BreakIterator.getCharacterInstance(Locale.ROOT);
            letters.setText(text);
            for (int start = letters.first(), end = letters.next(); end != BreakIterator.DONE; start = end, end = letters.next()) {
                var letter = text.substring(start, end);
                var bytes = letter.getBytes(UTF_8);
                var whole = bytes.length < 6 ? rule(bytes) : null;
                if (whole != null) {
                    plain.append(whole);
                    continue;
                }
                letter.codePoints().forEach(c -> {
                    var one = Character.toString(c);
                    var made = rule(one.getBytes(UTF_8));
                    plain.append(made != null ? made : one);
                });
            }
            return plain.toString();
        }

        /** What the first and shortest start of these bytes that is in the table becomes, or null. */
        private @Nullable String rule(byte[] key) {
            int node = offset(units[0]);
            for (byte b : key) {
                int c = b & 0xFF;
                if (c == 0) {
                    return null;
                }
                node ^= c;
                if (node < 0 || node >= units.length) {
                    return null;
                }
                int unit = units[node];
                if (label(unit) != c) {
                    return null;
                }
                node ^= offset(unit);
                if (hasLeaf(unit)) {
                    return node < units.length ? text(value(units[node])) : null;
                }
            }
            return null;
        }

        private String text(int at) {
            int end = at;
            while (end < texts.length && texts[end] != 0) {
                end++;
            }
            return new String(texts, at, end - at, UTF_8);
        }

        private static boolean hasLeaf(int unit) {
            return ((unit >>> 8) & 1) == 1;
        }

        private static int value(int unit) {
            return unit & 0x7FFF_FFFF;
        }

        private static int label(int unit) {
            return unit & 0x8000_00FF;
        }

        private static int offset(int unit) {
            return (unit >>> 10) << ((unit & (1 << 9)) >>> 6);
        }
    }
}

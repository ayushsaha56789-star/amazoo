package app.shop.search;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The model itself, worked out in plain Java, so that it runs the same on every computer that runs Java, with nothing
 * else to install: a BERT of 12 layers, each 384 numbers wide with 12 heads, as multilingual-e5-small is made. Its
 * numbers are read from the model's own model.safetensors: those of the layers are kept in memory, about 85 MB, while
 * the table of the 250,037 pieces of words, about 384 MB, stays in the file, of which the computer reads only the rows
 * of the pieces that come up. An Encoder never changes after it is read, so several searches may use it at once.
 */
final class Encoder {

    static final int WIDTH = 384;
    static final int HEADS = 12;
    static final int LAYERS = 12;
    static final int INNER = 1536;
    /** The most pieces the model can read at once. */
    static final int LONGEST = 512;
    private static final int HEAD = WIDTH / HEADS;
    private static final double EPSILON = 1e-12;
    /** Pieces worked out together, so that the numbers of a layer are fetched from memory once for all of them. */
    private static final int TOGETHER = 16;

    private final FloatBuffer words;
    private final int pieces;
    private final float[][] places;
    private final float[] kind;
    private final Norm first;
    private final Layer[] layers;

    private Encoder(FloatBuffer words, int pieces, float[][] places, float[] kind, Norm first, Layer[] layers) {
        this.words = words;
        this.pieces = pieces;
        this.places = places;
        this.kind = kind;
        this.first = first;
        this.layers = layers;
    }

    /** Reads model.safetensors, and finds in it every number the model needs, each of the size it must have. */
    static Encoder read(Path file) throws IOException {
        try (var tensors = Tensors.open(file)) {
            int pieces = tensors.shape("embeddings.word_embeddings.weight")[0];
            var words = tensors.mapped("embeddings.word_embeddings.weight", pieces, WIDTH);
            var places = tensors.rows("embeddings.position_embeddings.weight", LONGEST, WIDTH);
            // every piece is of the first kind
            var kind = tensors.rows("embeddings.token_type_embeddings.weight", 2, WIDTH)[0];
            var first = tensors.norm("embeddings.LayerNorm");
            var layers = new Layer[LAYERS];
            for (int l = 0; l < LAYERS; l++) {
                var at = "encoder.layer." + l + ".";
                layers[l] = new Layer(tensors.linear(at + "attention.self.query", WIDTH, WIDTH),
                        tensors.linear(at + "attention.self.key", WIDTH, WIDTH),
                        tensors.linear(at + "attention.self.value", WIDTH, WIDTH),
                        tensors.linear(at + "attention.output.dense", WIDTH, WIDTH), tensors.norm(at + "attention.output.LayerNorm"),
                        tensors.linear(at + "intermediate.dense", WIDTH, INNER), tensors.linear(at + "output.dense", INNER, WIDTH),
                        tensors.norm(at + "output.LayerNorm"));
            }
            if (tensors.has("encoder.layer." + LAYERS + ".attention.self.query.weight")) {
                throw new IOException("the model has more than " + LAYERS + " layers");
            }
            return new Encoder(words, pieces, places, kind, first, layers);
        }
    }

    /**
     * The vector of the pieces of a text: what the last layer makes of each piece, added up and made of length 1, as
     * the model was taught.
     */
    float[] vector(int[] ids) {
        int n = ids.length;
        if (n == 0 || n > LONGEST) {
            throw new IllegalArgumentException("the model reads from 1 to " + LONGEST + " pieces, and not " + n);
        }
        var x = new float[n][WIDTH];
        for (int t = 0; t < n; t++) {
            int id = ids[t];
            if (id < 0 || id >= pieces) {
                throw new IllegalArgumentException("the model knows no piece " + id);
            }
            words.get(id * WIDTH, x[t]);
            add(places[t], x[t]);
            add(kind, x[t]);
        }
        first.apply(x);
        for (var layer : layers) {
            x = layer.apply(x);
        }
        var vector = new float[WIDTH];
        for (var row : x) {
            add(row, vector);
        }
        return unit(vector);
    }

    /** The vector made of length 1, so that the product of two vectors says how close they are, at most 1. */
    static float[] unit(float[] vector) {
        double sum = 0;
        for (float x : vector) {
            sum += x * x;
        }
        if (sum > 0) {
            float length = (float) Math.sqrt(sum);
            for (int k = 0; k < vector.length; k++) {
                vector[k] /= length;
            }
        }
        return vector;
    }

    /**
     * y += a times x. Every loop over many numbers is one of these, as Java works such a loop out several numbers at a time
     * only when both rows start at their beginning.
     */
    private static void axpy(float a, float[] x, float[] y) {
        for (int k = 0; k < y.length; k++) {
            y[k] += a * x[k];
        }
    }

    private static void add(float[] x, float[] y) {
        for (int k = 0; k < y.length; k++) {
            y[k] += x[k];
        }
    }

    /** One layer: each piece looks at all the others, then is worked out on its own, each step with what came in added. */
    private record Layer(Linear query, Linear key, Linear value, Linear mixed, Norm afterMixing, Linear wide, Linear narrow,
            Norm after) {

        float[][] apply(float[][] x) {
            int n = x.length;
            var q = query.apply(x);
            var k = key.apply(x);
            var v = value.apply(x);
            var looked = new float[n][WIDTH];
            // for one head: its part of each key, turned so that a row holds one of its numbers for every piece, and its
            // part of each value
            var keys = new float[HEAD][n];
            var values = new float[n][HEAD];
            var scores = new float[n];
            var mix = new float[HEAD];
            float scale = (float) (1 / Math.sqrt(HEAD));
            for (int h = 0; h < HEADS; h++) {
                int head = h * HEAD;
                for (int s = 0; s < n; s++) {
                    for (int d = 0; d < HEAD; d++) {
                        keys[d][s] = k[s][head + d];
                    }
                    System.arraycopy(v[s], head, values[s], 0, HEAD);
                }
                for (int t = 0; t < n; t++) {
                    Arrays.fill(scores, 0);
                    for (int d = 0; d < HEAD; d++) {
                        axpy(q[t][head + d] * scale, keys[d], scores);
                    }
                    float most = Float.NEGATIVE_INFINITY;
                    for (float score : scores) {
                        most = Math.max(most, score);
                    }
                    double total = 0;
                    for (int s = 0; s < n; s++) {
                        scores[s] = (float) Math.exp(scores[s] - most);
                        total += scores[s];
                    }
                    Arrays.fill(mix, 0);
                    for (int s = 0; s < n; s++) {
                        axpy((float) (scores[s] / total), values[s], mix);
                    }
                    System.arraycopy(mix, 0, looked[t], head, HEAD);
                }
            }
            var y = mixed.apply(looked);
            for (int t = 0; t < n; t++) {
                add(x[t], y[t]);
            }
            afterMixing.apply(y);
            var inner = wide.apply(y);
            for (var row : inner) {
                for (int i = 0; i < row.length; i++) {
                    row[i] = gelu(row[i]);
                }
            }
            var z = narrow.apply(inner);
            for (int t = 0; t < n; t++) {
                add(y[t], z[t]);
            }
            after.apply(z);
            return z;
        }
    }

    /**
     * Numbers in, numbers out: each one out is its bias and the numbers in, each times its weight. "weights" holds, for
     * each number in, the weights of all numbers out.
     */
    private record Linear(float[][] weights, float[] bias) {

        float[][] apply(float[][] x) {
            int n = x.length;
            var y = new float[n][];
            for (int t = 0; t < n; t++) {
                y[t] = bias.clone();
            }
            for (int from = 0; from < n; from += TOGETHER) {
                int to = Math.min(n, from + TOGETHER);
                for (int i = 0; i < weights.length; i++) {
                    var row = weights[i];
                    for (int t = from; t < to; t++) {
                        axpy(x[t][i], row, y[t]);
                    }
                }
            }
            return y;
        }
    }

    /** Makes the numbers of each piece average 0 and spread 1, then gives each its own gain and bias. */
    private record Norm(float[] gain, float[] bias) {

        void apply(float[][] x) {
            for (var row : x) {
                double sum = 0;
                for (float value : row) {
                    sum += value;
                }
                double mean = sum / WIDTH;
                double spread = 0;
                for (float value : row) {
                    double d = value - mean;
                    spread += d * d;
                }
                double scale = 1 / Math.sqrt(spread / WIDTH + EPSILON);
                for (int k = 0; k < WIDTH; k++) {
                    row[k] = (float) ((row[k] - mean) * scale) * gain[k] + bias[k];
                }
            }
        }
    }

    /** The GELU of the model, by the error function. */
    static float gelu(float x) {
        return (float) (0.5 * x * (1 + erf(x / Math.sqrt(2))));
    }

    /** The error function, to within 1.5e-7 (Abramowitz and Stegun, 7.1.26). */
    static double erf(double x) {
        double z = Math.abs(x);
        double t = 1 / (1 + 0.3275911 * z);
        double y = 1 - ((((1.061405429 * t - 1.453152027) * t + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t
                * Math.exp(-z * z);
        return x < 0 ? -y : y;
    }

    /**
     * A model.safetensors: 8 bytes that say how long its list of numbers is, the list, as JSON, with the shape of each
     * set of numbers and where it lies, then the numbers themselves, each 4 bytes, the lowest byte first.
     */
    private static final class Tensors implements AutoCloseable {

        private final FileChannel channel;
        private final JsonNode list;
        private final ByteBuffer data;

        private Tensors(FileChannel channel, JsonNode list, ByteBuffer data) {
            this.channel = channel;
            this.list = list;
            this.data = data;
        }

        static Tensors open(Path file) throws IOException {
            var channel = FileChannel.open(file, StandardOpenOption.READ);
            try {
                long size = channel.size();
                var head = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
                fill(channel, head, 0);
                long length = head.getLong(0);
                if (length < 2 || length > 100_000_000 || 8 + length > size || size - 8 - length > Integer.MAX_VALUE) {
                    throw new IOException("the model is not a safetensors file");
                }
                var json = ByteBuffer.allocate((int) length);
                fill(channel, json, 8);
                JsonNode list;
                try {
                    list = JsonMapper.builder().build().readTree(new String(json.array(), UTF_8));
                } catch (JacksonException e) {
                    throw new IOException("the list of the model's numbers cannot be read: " + e.getOriginalMessage(), e);
                }
                // the mapping stays when the file is closed, and goes when nothing uses it anymore
                var data = channel.map(FileChannel.MapMode.READ_ONLY, 8 + length, size - 8 - length);
                return new Tensors(channel, list, data);
            } catch (IOException | RuntimeException e) {
                channel.close();
                throw e;
            }
        }

        private static void fill(FileChannel channel, ByteBuffer buffer, long at) throws IOException {
            while (buffer.hasRemaining()) {
                if (channel.read(buffer, at + buffer.position()) < 0) {
                    throw new IOException("the model is not a safetensors file");
                }
            }
        }

        boolean has(String name) {
            return list.has(name);
        }

        int[] shape(String name) throws IOException {
            var tensor = list.get(name);
            if (tensor == null || !tensor.path("shape").isArray()) {
                throw new IOException("the model has no " + name);
            }
            var shape = new int[tensor.get("shape").size()];
            for (int i = 0; i < shape.length; i++) {
                shape[i] = tensor.get("shape").get(i).asInt();
            }
            return shape;
        }

        /** Where the numbers lie, as they lie in the file, after checking their kind and their shape. */
        FloatBuffer mapped(String name, int... shape) throws IOException {
            var tensor = list.get(name);
            if (tensor == null) {
                throw new IOException("the model has no " + name);
            }
            if (!"F32".equals(tensor.path("dtype").asString())) {
                throw new IOException(name + " holds " + tensor.path("dtype").asString() + " and not F32");
            }
            var real = shape(name);
            if (shape.length > 0 && !Arrays.equals(real, shape)) {
                throw new IOException(name + " has the shape " + Arrays.toString(real) + " and not " + Arrays.toString(shape));
            }
            long count = 1;
            for (int d : real) {
                count *= d;
            }
            long from = tensor.path("data_offsets").path(0).asLong(-1);
            long to = tensor.path("data_offsets").path(1).asLong(-1);
            if (from < 0 || to != from + 4 * count || to > data.capacity()) {
                throw new IOException(name + " does not lie where the list says");
            }
            return data.slice((int) from, (int) (to - from)).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        }

        float[] numbers(String name, int... shape) throws IOException {
            var mapped = mapped(name, shape);
            var numbers = new float[mapped.capacity()];
            mapped.get(0, numbers);
            return numbers;
        }

        float[][] rows(String name, int count, int width) throws IOException {
            var mapped = mapped(name, count, width);
            var rows = new float[count][width];
            for (int r = 0; r < count; r++) {
                mapped.get(r * width, rows[r]);
            }
            return rows;
        }

        /** The weights of a Linear are kept as [out][in] in the file, and turned to [in][out]. */
        Linear linear(String name, int in, int out) throws IOException {
            var weights = rows(name + ".weight", out, in);
            var turned = new float[in][out];
            for (int o = 0; o < out; o++) {
                for (int i = 0; i < in; i++) {
                    turned[i][o] = weights[o][i];
                }
            }
            return new Linear(turned, numbers(name + ".bias", out));
        }

        Norm norm(String name) throws IOException {
            return new Norm(numbers(name + ".weight", WIDTH), numbers(name + ".bias", WIDTH));
        }

        @Override
        public void close() throws IOException {
            channel.close();
        }
    }
}

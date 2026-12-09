package app.shop.search;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * The small model that reads the meaning of a search, worked out by the server's own processor: multilingual-e5-small,
 * which knows Hindi, English and many other languages. It is fetched once, when the server or the laptop is set up, into
 * the folder of shop.meaning.folder, and each of its files is checked against its sum in meaning-model.txt before it is
 * used; while the shop runs, it asks nobody anything. The model is worked out in plain Java, by {@link Encoder}, so that
 * nothing else has to be installed and it runs the same on every computer. Without the folder, or when a file is missing
 * or another one, or the model cannot be read, the search reads only the words, as before.
 */
@Component
class ModelSense implements Sense {

    private static final Logger log = LoggerFactory.getLogger(ModelSense.class);
    /** The most pieces of a search, and of the text of a product, that are read; the model could read 512. */
    private static final int QUESTION = 64;
    private static final int PASSAGE = 128;
    /** Found with the sample shop; see docs/search-by-meaning.md. */
    private static final Bar BAR = new Bar(0.04, 0.04);

    private final @Nullable Path folder;
    private final ApplicationEventPublisher events;
    private volatile @Nullable Model model;

    /** The model, ready to be asked. */
    private record Model(Encoder encoder, Pieces pieces) {}

    /** One file of the model, as meaning-model.txt says it must be. */
    record File(String name, String sum, long size, String from) {

        static List<File> all() throws IOException {
            try (var in = ModelSense.class.getResourceAsStream("meaning-model.txt")) {
                if (in == null) {
                    throw new IOException("meaning-model.txt is missing");
                }
                var files = new ArrayList<File>();
                for (var line : new String(in.readAllBytes(), UTF_8).lines().map(String::strip).toList()) {
                    if (line.isEmpty() || line.startsWith("#")) {
                        continue;
                    }
                    var parts = line.split("\\s+");
                    if (parts.length != 4 || !parts[0].matches("[\\w.-]+") || !parts[1].matches("[0-9a-f]{64}")
                            || !parts[2].matches("\\d{1,12}")) {
                        throw new IOException("meaning-model.txt has a line that is not \"file sum size address\": " + line);
                    }
                    files.add(new File(parts[0], parts[1], Long.parseLong(parts[2]), parts[3]));
                }
                return files;
            }
        }

        void check(Path folder) throws IOException {
            var path = folder.resolve(name);
            if (!Files.isRegularFile(path)) {
                throw new IOException(name + " is missing");
            }
            if (Files.size(path) != size) {
                throw new IOException(name + " has " + Files.size(path) + " bytes, and not " + size);
            }
            if (!sum(path).equals(sum)) {
                throw new IOException(name + " is not the file it should be, as its SHA-256 sum is another one");
            }
        }

        private static String sum(Path path) throws IOException {
            try {
                var digest = MessageDigest.getInstance("SHA-256");
                try (var in = Files.newInputStream(path)) {
                    var buffer = new byte[1 << 16];
                    for (int n; (n = in.read(buffer)) > 0;) {
                        digest.update(buffer, 0, n);
                    }
                }
                return HexFormat.of().formatHex(digest.digest());
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    ModelSense(MeaningProperties properties, ApplicationEventPublisher events) {
        this.folder = properties.path().orElse(null);
        this.events = events;
    }

    @Override
    public boolean ready() {
        return model != null;
    }

    @Override
    public Bar bar() {
        return BAR;
    }

    /** The model was taught to read a search after "query: ", and the text it is compared with after "passage: ". */
    @Override
    public float[] question(String words) {
        return vector("query: " + words, QUESTION);
    }

    @Override
    public List<float[]> passages(List<String> texts) {
        return texts.stream().map(t -> vector("passage: " + t, PASSAGE)).toList();
    }

    /** The shop starts without waiting for the model: until it is read, the search reads only the words. */
    @EventListener(ApplicationReadyEvent.class)
    void open() {
        if (folder == null) {
            log.info("Search by meaning is off, as shop.meaning.folder is not set: the search reads only the words");
        } else if (!Files.isDirectory(folder)) {
            log.info("Search by meaning is off, as {} is not there: the search reads only the words", folder);
        } else {
            Thread.ofPlatform().daemon().name("meaning").start(this::load);
        }
    }

    /**
     * Reads the model, tries it once, and then says so, for the texts of the products to be read. Whatever goes wrong
     * leaves the search as it was, reading only the words.
     */
    boolean load() {
        var folder = this.folder;
        if (folder == null) {
            return false;
        }
        long start = System.nanoTime();
        try {
            for (var file : File.all()) {
                file.check(folder);
            }
            var pieces = Pieces.read(folder.resolve("tokenizer.json"));
            var encoder = Encoder.read(folder.resolve("model.safetensors"));
            model = new Model(encoder, pieces);
            question("hello");
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            model = null;
            log.warn("Search by meaning is off, so the search reads only the words. The model in {} cannot be used: {}",
                    folder, e.getMessage());
            return false;
        }
        log.info("Search by meaning is on, with the model in {}, read in {} ms", folder, (System.nanoTime() - start) / 1_000_000);
        events.publishEvent(new Ready());
        return true;
    }

    private float[] vector(String text, int most) {
        var model = this.model;
        if (model == null) {
            throw new IllegalStateException("the model is not ready");
        }
        return model.encoder.vector(model.pieces.of(text, most));
    }
}

package app.shop.search;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import app.shop.search.Shelf.Item;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * Which products come close in meaning to a search, by the vectors of the Sense. The vector of a product is made once
 * for its text, and kept while that text is on the shelf; when many products are new, as after a start, they are read
 * in the background, one at a time. The vectors of the latest searches are kept as well. The model reads for two searches
 * at most at the same time: a third one reads only the words, as does every search while the model fails.
 */
@Component
class Likeness implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(Likeness.class);
    /**
     * Products without a vector are read during a search for this long at most, after its own vector is made; the others
     * wait for the background, and the search does without them.
     */
    private static final long NOW_NANOS = TimeUnit.MILLISECONDS.toNanos(300);
    private static final int QUESTIONS = 256;
    private static final long WAIT_MILLIS = 200;
    private static final long QUIET_NANOS = TimeUnit.HOURS.toNanos(1);

    private final Sense sense;
    private final Map<String, float[]> passages = new ConcurrentHashMap<>();
    private final Map<String, float[]> questions = Collections.synchronizedMap(new LinkedHashMap<>(QUESTIONS, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, float[]> eldest) {
            return size() > QUESTIONS;
        }
    });
    private final Semaphore turns = new Semaphore(2);
    private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("meaning-shelf").factory());
    private final AtomicReference<@Nullable List<Item>> next = new AtomicReference<>();
    private final AtomicLong warned = new AtomicLong(System.nanoTime() - QUIET_NANOS);
    private volatile List<Item> read = List.of();

    Likeness(Sense sense) {
        this.sense = sense;
    }

    /**
     * The products of the pool that come close enough in meaning to the words, with how close they come, at most 1; or
     * none, also when the model cannot say now. "shelf" are all products on sale: a product must stand out from the one
     * in their middle, as every text comes somewhat close to every search.
     */
    Map<Long, Double> closest(String words, List<Item> pool, List<Item> shelf) {
        var close = of(words, pool, shelf);
        if (close.isEmpty()) {
            return Map.of();
        }
        var bar = sense.bar();
        double least = middle(close.values()) + bar.above();
        var ids = pool.stream().map(Item::id).collect(Collectors.toSet());
        var near = close.entrySet().stream().filter(e -> ids.contains(e.getKey()) && e.getValue() >= least).toList();
        double best = near.stream().mapToDouble(Map.Entry::getValue).max().orElse(1);
        return near.stream().filter(e -> e.getValue() >= best - bar.below())
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /**
     * How close in meaning each product of the pool and of the shelf is to the words, as far as its vector is known by
     * now. Those of the pool are read first.
     */
    Map<Long, Double> of(String words, List<Item> pool, List<Item> shelf) {
        if (words.isBlank() || !sense.ready()) {
            return Map.of();
        }
        keep(shelf);
        boolean turn = false;
        try {
            turn = turns.tryAcquire(WAIT_MILLIS, TimeUnit.MILLISECONDS);
            if (!turn) {
                return Map.of();
            }
            long until = System.nanoTime() + NOW_NANOS;
            var question = questions.get(words);
            if (question == null) {
                question = sense.question(words);
                questions.put(words, question);
            }
            var items = Stream.concat(pool.stream(), shelf.stream()).toList();
            var made = new HashMap<String, float[]>();
            for (var text : items.stream().map(Item::about).filter(t -> !passages.containsKey(t)).distinct().toList()) {
                if (System.nanoTime() - until >= 0) {
                    break;
                }
                made.putAll(read(List.of(text)));
            }
            var close = new HashMap<Long, Double>();
            for (var item : items) {
                var passage = made.getOrDefault(item.about(), passages.get(item.about()));
                if (passage != null) {
                    close.putIfAbsent(item.id(), dot(question, passage));
                }
            }
            return close;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Map.of();
        } catch (RuntimeException e) {
            failed(e);
            return Map.of();
        } finally {
            if (turn) {
                turns.release();
            }
        }
    }

    /** The one in the middle: as many come closer as come less close. */
    static double middle(Collection<Double> values) {
        var sorted = values.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        int half = sorted.length / 2;
        return sorted.length % 2 == 1 ? sorted[half] : (sorted[half - 1] + sorted[half]) / 2;
    }

    /** When the shelf is another one, the vectors of its new texts are made in the background, and those of old texts go. */
    void keep(List<Item> shelf) {
        if (shelf != read && next.getAndSet(shelf) == null) {
            worker.execute(this::refresh);
        }
    }

    private void refresh() {
        var shelf = next.getAndSet(null);
        if (shelf == null) {
            return;
        }
        read = shelf;
        var texts = shelf.stream().map(Item::about).collect(Collectors.toSet());
        passages.keySet().retainAll(texts);
        long start = System.nanoTime();
        int count = 0;
        for (var text : texts) {
            if (!sense.ready() || next.get() != null) {
                // another shelf is waiting, and is read next
                return;
            }
            if (passages.containsKey(text)) {
                continue;
            }
            turns.acquireUninterruptibly();
            try {
                read(List.of(text));
                count++;
            } catch (RuntimeException e) {
                failed(e);
                return;
            } finally {
                turns.release();
            }
        }
        if (count > 0) {
            log.info("Search by meaning has read the texts of {} products, in {} s", count,
                    TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start));
        }
    }

    private Map<String, float[]> read(List<String> texts) {
        if (texts.isEmpty()) {
            return Map.of();
        }
        var vectors = sense.passages(texts);
        var made = new HashMap<String, float[]>();
        for (int i = 0; i < texts.size(); i++) {
            made.put(texts.get(i), vectors.get(i));
        }
        passages.putAll(made);
        return made;
    }

    private static double dot(float[] a, float[] b) {
        double sum = 0;
        for (int k = 0; k < Math.min(a.length, b.length); k++) {
            sum += a[k] * b[k];
        }
        return sum;
    }

    /** Said at most once an hour, so that a model that keeps failing does not fill the log. */
    private void failed(RuntimeException e) {
        long now = System.nanoTime();
        long last = warned.get();
        if (now - last >= QUIET_NANOS && warned.compareAndSet(last, now)) {
            log.warn("Search by meaning failed, so the search reads only the words for now", e);
        }
    }

    @Override
    public void destroy() {
        worker.shutdownNow();
    }
}

package app.shop.search;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Primary;

/**
 * The model of the tests, so that they need no download: it knows three things, each by a few words in English, Hindi
 * and Hinglish, and nothing else. Each test that turns it on turns it off again, so that the other tests read only the
 * words, as a shop without the model does.
 */
@TestComponent
@Primary
public class FakeSense implements Sense {

    private static final List<Set<String>> THINGS = List.of(Set.of("mug", "cup", "chai", "tea", "कप", "चाय"),
            Set.of("bottle", "botal", "बोतल"), Set.of("umbrella", "chhata", "छाता"));
    private static final Pattern BETWEEN = Pattern.compile("[^\\p{L}\\p{M}\\p{N}]+");

    private volatile boolean on;
    private volatile boolean failing;

    public void on() {
        on = true;
        failing = false;
    }

    /** As a model that is there, but fails each time it is asked. */
    public void failing() {
        on = true;
        failing = true;
    }

    public void off() {
        on = false;
        failing = false;
    }

    @Override
    public boolean ready() {
        return on;
    }

    @Override
    public Bar bar() {
        return new Bar(0.5, 0.2);
    }

    @Override
    public float[] question(String words) {
        return vector(words);
    }

    @Override
    public List<float[]> passages(List<String> texts) {
        return texts.stream().map(this::vector).toList();
    }

    private float[] vector(String text) {
        if (failing) {
            throw new IllegalStateException("the fake model fails, as the test asked");
        }
        var vector = new float[THINGS.size()];
        for (var word : BETWEEN.split(text.toLowerCase(Locale.ROOT))) {
            for (int k = 0; k < THINGS.size(); k++) {
                if (THINGS.get(k).contains(word)) {
                    vector[k]++;
                }
            }
        }
        return Encoder.unit(vector);
    }
}

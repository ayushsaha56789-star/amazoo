package app.shop.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Map;
import java.util.Set;

import app.shop.search.Shelf.Item;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Which products come close enough in meaning, with a model that reads how close each text is from a table. */
class LikenessTests {

    /** A model that says, for every search, how close each text is, from 1 for the same to 0. */
    static final class Table implements Sense {

        private final Map<String, Double> close;
        volatile boolean ready = true;
        volatile boolean failing;

        Table(Map<String, Double> close) {
            this.close = close;
        }

        @Override
        public boolean ready() {
            return ready;
        }

        @Override
        public Bar bar() {
            return new Bar(0.04, 0.2);
        }

        @Override
        public float[] question(String words) {
            fail();
            return new float[] {1, 0};
        }

        @Override
        public List<float[]> passages(List<String> texts) {
            fail();
            return texts.stream().map(t -> {
                double c = close.getOrDefault(t, 0.0);
                return new float[] {(float) c, (float) Math.sqrt(1 - c * c)};
            }).toList();
        }

        private void fail() {
            if (failing) {
                throw new IllegalStateException("the model fails, as the test asked");
            }
        }
    }

    static Item item(long id, String about) {
        return new Item(id, "home", (int) id, "India", "india", 1, Map.of(), Set.of(), List.of(), about);
    }

    final Table table = new Table(Map.of("a", 0.95, "b", 0.80, "c", 0.70, "d", 0.40));
    final Likeness likeness = new Likeness(table);
    final List<Item> shelf = List.of(item(1, "a"), item(2, "b"), item(3, "c"), item(4, "d"));

    @AfterEach
    void stop() {
        likeness.destroy();
    }

    @Test
    void aProductMustStandOutFromTheMiddleOfTheShop() {
        assertThat(Likeness.middle(List.of(0.4, 0.95, 0.7, 0.8))).isCloseTo(0.75, within(1e-9));
        assertThat(Likeness.middle(List.of(0.4, 0.95, 0.7))).isEqualTo(0.7);
        // the middle of the shop is 0.75, so that "b" at 0.80 comes through, and "c" at 0.70 does not
        assertThat(likeness.closest("some words", shelf, shelf)).containsOnlyKeys(1L, 2L);
    }

    @Test
    void theClosestComeThroughWithThoseNearlyAsClose() {
        var close = likeness.closest("some words", shelf, shelf);
        assertThat(close).containsOnlyKeys(1L, 2L);
        assertThat(close.get(1L)).isGreaterThan(close.get(2L));
    }

    @Test
    void onlyThePoolCountsAndNothingFarComesThrough() {
        assertThat(likeness.closest("some words", List.of(item(2, "b"), item(3, "c"), item(4, "d")), shelf)).containsOnlyKeys(2L);
        assertThat(likeness.closest("some words", List.of(item(3, "c"), item(4, "d")), shelf)).isEmpty();
        assertThat(likeness.closest(" ", shelf, shelf)).isEmpty();
    }

    @Test
    void aModelThatIsNotReadyOrFailsFindsNothing() {
        table.ready = false;
        assertThat(likeness.closest("some words", shelf, shelf)).isEmpty();
        table.ready = true;
        table.failing = true;
        assertThat(likeness.closest("other words", shelf, shelf)).isEmpty();
        table.failing = false;
        assertThat(likeness.closest("other words", shelf, shelf)).containsOnlyKeys(1L, 2L);
    }
}

package app.shop.search;

import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/**
 * What a person is looking for. "with" are the filters they picked, "without" the chips they took away. "exact" means
 * that the spelling is meant as it is written.
 */
public record Ask(String words, @Nullable String department, List<String> with, Set<String> without, boolean exact,
        Order order, int from, int most) {

    public enum Order { MATCH, PRICE, FAST, ORIGIN }
}

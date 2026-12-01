package app.shop.search;

import java.util.List;

/**
 * What was found and how the sentence was understood. "near" means that nothing fits everything, and these are the
 * closest products. "total" counts all of them, also those on later pages.
 */
public record Found(List<Hit> hits, int total, boolean near, List<Chip> chips, List<Repair> repairs, List<String> leftOut,
        List<Filter> filters) {

    /** A product, and the one of its variants that fits best. */
    public record Hit(long product, long variant) {}

    /** "word" says that it comes from the sentence, and not from the filters. */
    public record Chip(String key, String label, boolean word) {}

    public record Repair(String typed, String used) {}

    public record Filter(String kind, String label, List<Option> options) {}

    /** "count" says how many products are left when this option is picked. */
    public record Option(String key, String label, int count, boolean on, String hex) {}
}

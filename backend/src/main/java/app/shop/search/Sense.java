package app.shop.search;

import java.util.List;

/**
 * What reads the meaning of words. It turns a search, and the text of a product, each into a row of numbers of length
 * 1, a vector: the closer two meanings are, the larger the product of their vectors, at most 1.
 */
interface Sense {

    /** Whether it can be asked now. */
    boolean ready();

    /** The vector of what somebody searched for. */
    float[] question(String words);

    /** The vectors of the texts of products, in their order. */
    List<float[]> passages(List<String> texts);

    /** How close a product must come to a search to be shown. */
    Bar bar();

    /**
     * At least "above" over the product in the middle of all those on sale, and not more than "below" under the product
     * that comes closest.
     */
    record Bar(double above, double below) {}

    /** Said once the model can be asked, for the texts of the products to be read before anybody searches. */
    record Ready() {}
}

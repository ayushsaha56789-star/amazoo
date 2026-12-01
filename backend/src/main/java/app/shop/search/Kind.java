package app.shop.search;

import java.util.Locale;

/** What a word can mean. */
public enum Kind {
    WORD, USE, PERSON, MATERIAL, OCCASION, COLOUR, SIZE, ORIGIN, PRICE, FAST, CHEAP, SKIP;

    /** Of several of these, one is enough: nothing is red and blue at once. */
    boolean either() {
        return this == COLOUR || this == SIZE || this == ORIGIN || this == MATERIAL || this == PERSON;
    }

    /** These are never given up, not even when nothing fits everything. */
    boolean hard() {
        return this == PRICE || this == PERSON;
    }

    /** These only change the order. */
    boolean order() {
        return this == FAST || this == CHEAP;
    }

    String code() {
        return name().toLowerCase(Locale.ROOT);
    }
}

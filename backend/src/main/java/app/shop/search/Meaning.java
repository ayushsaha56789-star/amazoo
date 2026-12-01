package app.shop.search;

import java.util.List;

/**
 * One line of the word list: all these words mean the same thing. "label" is what the chip says; "{word}" in it stands
 * for the word that was typed, and without a label the chip shows the value.
 */
public record Meaning(long id, Kind kind, String value, String label, List<String> words) {}

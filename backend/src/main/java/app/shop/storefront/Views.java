package app.shop.storefront;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import app.shop.search.Found.Chip;
import app.shop.search.Found.Filter;
import app.shop.search.Found.Repair;

import org.jspecify.annotations.Nullable;

/**
 * What the website shows. Money is text with two digits behind the point ("599.00"), so no browser can round it, and
 * every sum is worked out here.
 */
final class Views {

    private Views() {}

    record ShopInfo(String name, String deliveryCharge, String freeFrom, String cashLimit, int mostOfOne, Place place,
            List<Department> departments, List<String> examples) {}

    record Place(String pin, String name) {}

    record Department(String slug, String name) {}

    /**
     * A wall of products and how the search was understood. "near" says that nothing fits everything and these are the
     * closest ones. "total" counts all of them, not only the ones on this page.
     */
    record Wall(List<Card> cards, boolean more, int total, boolean near, List<Chip> chips, List<Repair> repairs,
            List<String> leftOut, List<Filter> filters) {}

    /** One product on a wall of products, in one colour. */
    record Card(String slug, String name, String colour, @Nullable Picture picture, Money price, Arrival arrival,
            boolean soldOut, boolean video) {}

    record Picture(UUID id, String alt, String tone, int width, int height, List<Integer> widths) {}

    /** The items with their tax, the delivery, and what a person really pays at the door. */
    record Money(String items, String delivery, String door) {}

    record Arrival(LocalDate date, String day, String label) {}

    record ProductPage(String slug, String name, String summary, Department department, List<Colour> colours,
            List<String> sizes, List<Choice> choices, List<String> facts, int returnDays, List<LabelLine> label,
            Arrival arrival, Place place, List<Clip> videos) {}

    /** A short video without sound. The caption says what it shows. */
    record Clip(UUID id, String caption, int seconds, int width, int height, List<Integer> widths, Picture poster) {}

    /** A product as it moves. */
    record Reel(Clip clip, Card card) {}

    record Reels(List<Reel> reels, boolean more) {}

    record Colour(String name, String hex, boolean soldOut, List<Picture> pictures) {}

    /** One colour in one size. "left" is only said when it is fewer than a person may order. */
    record Choice(long id, String colour, String size, Money price, @Nullable String mrp, @Nullable String unitPrice,
            boolean soldOut, @Nullable Integer left, List<PricePoint> history) {}

    record PricePoint(LocalDate from, String amount) {}

    record LabelLine(String name, String value) {}
}

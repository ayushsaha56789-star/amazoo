package app.shop.storefront;

import java.time.Instant;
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

    /**
     * "films": some product on sale has a film to watch, so the videos page has something to show. "online": shoppers
     * can pay online, so an order above the cash limit can be placed all the same.
     */
    record ShopInfo(String name, String deliveryCharge, String freeFrom, String cashLimit, int mostOfOne, Place place,
            List<Department> departments, List<String> examples, boolean films, boolean online) {}

    record Place(String pin, String name) {}

    /**
     * Who runs the shop and how to reach a person, as the help page shows it: the seller's legal name (or the shop's,
     * until there is one), its address and GSTIN, customer care, and the grievance officer that the e-commerce rules ask
     * for. What the owner has not written yet is empty.
     */
    record Help(String seller, String address, String gstin, String carePhone, String careEmail, String careHours,
            String officerName, String officerDesignation, String officerPhone, String officerEmail) {}

    record Department(String slug, String name) {}

    /**
     * A wall of products and how the search was understood. "near" says that nothing fits everything and these are the
     * closest ones. "total" counts all of them, not only the ones on this page. "meaning" says that the words alone did
     * not find it all, and these products come closest to what the whole search means.
     */
    record Wall(List<Card> cards, boolean more, int total, boolean near, List<Chip> chips, List<Repair> repairs,
            List<String> leftOut, List<Filter> filters, boolean meaning) {}

    /**
     * One product on a wall of products, in one colour. "variant" is what a press on + puts in the cart when there is
     * nothing to choose: one size only. Without it, + asks for the size first.
     */
    record Card(String slug, String name, String colour, @Nullable Picture picture, Money price, Arrival arrival,
            boolean soldOut, boolean video, @Nullable Long variant) {}

    record Picture(UUID id, String alt, String tone, int width, int height, List<Integer> widths) {}

    /** The items with their tax, the delivery, and what a person really pays at the door. */
    record Money(String items, String delivery, String door) {}

    record Arrival(LocalDate date, String day, String label) {}

    /**
     * Other things to look at, next to a product or the cart, in rows that each say why their things are there. A row
     * without things is left out, so there may be none.
     */
    record Picks(List<PickRow> rows) {}

    /**
     * A row of other things, as cards of things that can be bought now. CHOSEN: what the shop's team chose to go well
     * with the product, or with the things in the cart, in the team's order. TOGETHER: what at least 3 different shoppers
     * bought in one order with the product, or with a thing in the cart, those of the most shoppers first. DEPARTMENT:
     * more of the department of the product, or of the newest thing in the cart, in the shop's order. "title" says why
     * in words. A thing is in one row only.
     */
    record PickRow(PickReason reason, String title, List<Card> cards) {}

    enum PickReason { CHOSEN, TOGETHER, DEPARTMENT }

    /** "seller" says who sells it, as the e-commerce rules ask every product page to say. */
    record ProductPage(String slug, String name, String summary, Department department, List<Colour> colours,
            List<String> sizes, List<Choice> choices, List<String> facts, int returnDays, List<LabelLine> label,
            Arrival arrival, Place place, List<Clip> videos, @Nullable Model model, SoldBy seller) {}

    /**
     * Who sells a product. The shop itself has no "id": how to reach it is on the help page. Another seller has the
     * number of their own page, "place" says the town and the state their parcels come from, and "rating" how buyers
     * rate them; the shop itself has none, as its products have their reviews.
     */
    record SoldBy(@Nullable Long id, String name, String place, @Nullable SellerRating rating) {}

    /** How many buyers rated a seller, and their average stars, to one decimal; 0 and 0 when nobody did yet. */
    record SellerRating(int ratings, double average) {}

    /**
     * Another seller as shoppers see them, as the e-commerce rules ask: the name on their products and the business
     * behind it, the address their parcels come from, the GSTIN, the Udyam number and the website ("" when they have
     * none), customer care, and the grievance officer, with a phone, an email address or both. "since" is the day the
     * shop approved them; "selling" says whether they sell now, and "rating" how buyers rate them.
     */
    record SellerPage(long id, String name, String business, String address, String gstin, String udyam,
            String carePhone, String careEmail, String website, String officerName, String officerDesignation,
            String officerPhone, String officerEmail, @Nullable LocalDate since, boolean selling,
            SellerRating rating) {}

    /** A short video without sound. The caption says what it shows. */
    record Clip(UUID id, String caption, int seconds, int width, int height, List<Integer> widths, Picture poster) {}

    /**
     * A 3D model of the product, at /media/{id}/model.glb, to turn and look at from every side, and on a phone to
     * stand in one's room. "bytes" says how much a phone fetches to show it; "colours" are those of the product's
     * colours it can be shown in (by the same names), the others look as the model does at first.
     */
    record Model(UUID id, String alt, long bytes, List<String> colours) {}

    /** A product as it moves. */
    record Reel(Clip clip, Card card) {}

    record Reels(List<Reel> reels, boolean more) {}

    record Colour(String name, String hex, boolean soldOut, List<Picture> pictures) {}

    /** One colour in one size. "left" is only said when it is fewer than a person may order. */
    record Choice(long id, String colour, String size, Money price, @Nullable String mrp, @Nullable String unitPrice,
            boolean soldOut, @Nullable Integer left, List<PricePoint> history) {}

    record PricePoint(LocalDate from, String amount) {}

    record LabelLine(String name, String value) {}

    /**
     * A cart, newest thing first. "count" is how many things are in it, all together, and "version" grows with every
     * change, so that of two answers the newer one wins. "arrival" is the day the last of the things arrives, and is
     * not said while nothing can be sent.
     */
    record CartPage(int version, int count, List<CartLine> lines, CartTotal total, @Nullable Arrival arrival,
            Place place) {}

    /**
     * One thing in the cart. "each" is today's price, and "was" the price when it was put in, only when that was
     * different. "sum" counts only what can be sent. "left" is only said when it is fewer than a person may order;
     * "most" is how many the cart takes now. "seller" is the name of another seller who sells it, not said when the
     * shop sells it itself.
     */
    record CartLine(long variant, String slug, String name, String colour, String size, @Nullable Picture picture,
            int quantity, int most, String each, String sum, @Nullable String was, @Nullable Integer left, Stand stand,
            @Nullable String seller) {}

    /** FEW: fewer are left than are in the cart, and only those are counted. STOPPED: not sold any more. */
    enum Stand { OK, FEW, SOLD_OUT, STOPPED }

    /** A wishlist, newest thing first. "version" grows with every change, so that of two answers the newer one wins. */
    record WishlistPage(int version, int count, List<WishRow> rows) {}

    /**
     * One saved thing: a product in one colour, with its size once one is chosen. "variant" is what "Move to cart" puts
     * in the cart; there is none while a size is still to be chosen. "price" is today's price, of the cheapest size
     * while none is chosen, and is not said when it is not sold any more; "was" is the price when it was saved, only
     * when that was different. "left" is only said when it is fewer than a person may order. Stand is OK, SOLD_OUT or
     * STOPPED.
     */
    record WishRow(String slug, String name, String colour, String size, @Nullable Picture picture,
            @Nullable Long variant, @Nullable String price, @Nullable String was, @Nullable Integer left, Stand stand,
            Instant saved) {}

    /** Both lists, after a thing moved from one to the other. */
    record Lists(CartPage cart, WishlistPage wishlist) {}

    /**
     * Whether the wishlist of the shopper is shared. "token" is the end of its link and "since" when the link was made,
     * both not said while it is not shared; "title" is the name the list shows, "" for none.
     */
    record ListSharing(boolean shared, @Nullable String token, String title, @Nullable Instant since) {}

    /**
     * A wishlist as its link shows it to anybody: the name its owner gave it ("" for none), and the things on it that
     * are still sold, at today's prices, newest first. Never who made it, when a thing was saved, or what it cost then.
     */
    record SharedList(String title, int count, List<SharedThing> rows) {}

    /**
     * One thing on a shared list, as in the wishlist: "variant" is what goes into the cart, and there is none while a
     * size is still to be chosen. "left" is only said when it is fewer than a person may order. Stand is OK or SOLD_OUT.
     */
    record SharedThing(String slug, String name, String colour, String size, @Nullable Picture picture,
            @Nullable Long variant, String price, @Nullable Integer left, Stand stand) {}

    /**
     * What the things that can be sent cost. "door" is what is paid: the things, less what the coupon takes off, and
     * the delivery, which goes by the things before the coupon. "toFree" is what is missing for free delivery, and is
     * not said when delivery is free. Cash on delivery goes up to "cashLimit" at the door. "coupon" is the coupon of
     * the cart, if it has one.
     */
    record CartTotal(String items, String delivery, String door, String freeFrom, @Nullable String toFree,
            String cashLimit, boolean overCashLimit, @Nullable CartCoupon coupon) {}

    /**
     * The coupon of a cart: its code, what it asks in words, and what it takes off now; or, when it takes nothing off,
     * "why", such as what is missing for it. A coupon that takes nothing stays in the cart until the shopper takes it
     * out, but an order is not placed with it.
     */
    record CartCoupon(String code, String rules, @Nullable String off, @Nullable String why) {}
}

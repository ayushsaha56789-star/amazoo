package app.shop.catalogue;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A product as people know it. What it costs and how many are left belongs to its variants, in other modules. "seller"
 * is the row of seller it belongs to, the shop's own or another seller's, and "sells" whether that seller may sell now.
 */
public record Product(long id, String slug, State state, int version, Category category, String name, String summary,
        List<String> facts, int dispatchDays, int returnDays, Label label, Tax tax, List<Variant> variants,
        List<Photo> photos, List<Video> videos, @Nullable Model model, List<Tag> tags, long seller, boolean sells) {

    public enum State { DRAFT, LIVE, STOPPED }

    /** One colour in one size. The sort order is the order the owner gave. */
    public record Variant(long id, String sku, String colour, String colourHex, String size, boolean active,
            @Nullable BigDecimal mrp) {}

    /** A photo belongs to one colour, or to all of them when the colour is empty. */
    public record Photo(long id, UUID media, String colour, String alt) {}

    public record Video(long id, UUID media, UUID poster, String caption) {}

    /** A 3D model, which shoppers turn and look at from every side, and the words that say what it shows. */
    public record Model(UUID media, String alt) {}

    public record Tag(String kind, String value) {}

    /** What the law wants to see beside the price. */
    public record Label(String countryOfOrigin, String commonName, String netQuantity, String makerRole, String makerName,
            String makerAddress, @Nullable BigDecimal unitAmount, String unitName, String careName, String careAddress,
            String carePhone, String careEmail) {}

    /**
     * What its invoices say about its tax, from the owner's accountant: the HSN code of the goods, empty or of 4, 6 or 8
     * digits, and the GST rate in percent, none until it is given. Prices include the tax.
     */
    public record Tax(String hsn, @Nullable BigDecimal gstRate) {}

    /**
     * Whether shoppers may buy it now: put on sale, and its seller sells. A product of a seller who is stopped, or while
     * the owner has not set the commission, stays "live" for its seller, but is not on sale.
     */
    public boolean onSale() {
        return state == State.LIVE && sells;
    }

    public List<Variant> activeVariants() {
        return variants.stream().filter(Variant::active).toList();
    }
}

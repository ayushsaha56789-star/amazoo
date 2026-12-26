package app.shop.backoffice;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

/** What the admin website sends and gets. Every name here is a name in the API contract, so each one is unique. */
final class Forms {

    private Forms() {}

    /** The shape the photo of the shared website parts takes. */
    record Image(UUID id, String alt, String tone, int width, int height, List<Integer> widths) {}

    /** One line of the product list. "missing" says what it still needs before it can go on sale. */
    /**
     * "seller" is the name shoppers see of whom it belongs to, the shop's own or another seller. "notOnSale" says why a
     * product put on sale is not on sale all the same: its seller is stopped, or the commission is not set yet.
     */
    record ProductRow(long id, String name, String department, String state, @Nullable Image photo, int sizes,
            @Nullable BigDecimal priceFrom, int left, boolean fewLeft, List<String> missing, String seller,
            @Nullable String notOnSale) {}

    /** "sellers" to keep the products of one, when the shop has other sellers; none on a seller's own pages. */
    record ProductList(List<ProductRow> rows, int total, int page, int pages, List<SellerChoice> sellers) {}

    record SellerChoice(long id, String name) {}

    record TagText(
            @NotNull @Pattern(regexp = "use|person|material|occasion|word", message = "Choose what this tag says.") String kind,
            @NotBlank(message = "A tag cannot be empty.") @Size(max = 40, message = "A tag has at most 40 letters.") String value) {}

    /** What the law wants to see beside the price. Everything may stay empty while the product is a draft. */
    record LabelText(
            @NotNull @Size(max = 60, message = "At most 60 letters.") String countryOfOrigin,
            @NotNull @Size(max = 120, message = "At most 120 letters.") String commonName,
            @NotNull @Size(max = 60, message = "At most 60 letters.") String netQuantity,
            @NotNull @Pattern(regexp = "maker|packer|importer", message = "Choose maker, packer or importer.") String makerRole,
            @NotNull @Size(max = 120, message = "At most 120 letters.") String makerName,
            @NotNull @Size(max = 300, message = "At most 300 letters.") String makerAddress,
            @Nullable @Positive(message = "The amount must be more than 0.") BigDecimal unitAmount,
            @NotNull @Size(max = 20, message = "At most 20 letters.") String unitName,
            @NotNull @Size(max = 120, message = "At most 120 letters.") String careName,
            @NotNull @Size(max = 300, message = "At most 300 letters.") String careAddress,
            @NotNull @Pattern(regexp = "|\\+?[0-9][0-9 -]{6,18}[0-9]",
                    message = "Please write the phone number with digits, such as 1800 123 4567.") String carePhone,
            @NotNull @Email(message = "This email address does not look right.")
            @Size(max = 120, message = "At most 120 letters.") String careEmail) {}

    /**
     * The tax of a product as its invoices say it, from the owner's accountant: its HSN code and its GST rate in percent.
     * Both may stay empty until then; with a GSTIN, its orders cannot be packed without the rate.
     */
    record TaxText(
            @NotNull @Pattern(regexp = "|[0-9]{4}|[0-9]{6}|[0-9]{8}", message = "An HSN code has 4, 6 or 8 digits.") String hsn,
            @Nullable BigDecimal gstRate) {}

    /** The version is the one the person was looking at, so nobody overwrites somebody else unseen. 0 for a new one. */
    record ProductText(
            int version,
            @Positive(message = "Please choose a department.") long department,
            @NotBlank(message = "Please give the product a name.") @Size(max = 120, message = "A name has at most 120 letters.") String name,
            @NotNull @Size(max = 3000, message = "The description has at most 3000 letters.") String summary,
            @NotNull @Size(max = 15, message = "At most 15 short facts.")
            List<@NotBlank(message = "A fact cannot be empty.") @Size(max = 200, message = "A fact has at most 200 letters.") String> facts,
            @Min(value = 1, message = "Dispatch takes 1 to 30 days.") @Max(value = 30, message = "Dispatch takes 1 to 30 days.") int dispatchDays,
            @Min(value = 0, message = "Returns are open for 0 to 60 days.") @Max(value = 60, message = "Returns are open for 0 to 60 days.") int returnDays,
            @NotNull @Valid LabelText label,
            @NotNull @Valid TaxText tax,
            @NotNull @Size(max = 40, message = "At most 40 tags.") List<@NotNull @Valid TagText> tags) {}

    /** One size or colour with what it costs and how many are left. Price and stock are changed one at a time. */
    record VariantRow(long id, String sku, String colour, String colourHex, String size, @Nullable BigDecimal mrp,
            @Nullable BigDecimal price, int left) {}

    record PhotoRow(long id, String colour, String alt, Image image) {}

    record VideoRow(long id, String caption, UUID media, double seconds, List<Integer> widths, Image poster) {}

    /** The product's 3D model: what it shows, its size in bytes and the colours (variants) it can be shown in. */
    record ModelRow(UUID media, String alt, long bytes, List<String> variants) {}

    /** A product as the admin website shows it. "canFilm" says whether this server can take videos. */
    record ProductForm(long id, String slug, String state, ProductText text, List<VariantRow> variants,
            List<PhotoRow> photos, List<VideoRow> videos, @Nullable ModelRow model, List<String> missing,
            boolean canFilm, String seller, @Nullable String notOnSale) {}

    /** An id of 0 is a new one. The price and stock of a size are kept, also when its name changes. */
    record VariantText(
            long id,
            @NotBlank(message = "Every size needs its own SKU, the code on its label.")
            @Pattern(regexp = "[A-Za-z0-9._/-]{0,40}", message = "Letters, digits and - . _ / only, at most 40.") String sku,
            @NotNull @Size(max = 40, message = "At most 40 letters.") String colour,
            @NotNull @Pattern(regexp = "|#[0-9a-fA-F]{6}", message = "Choose a colour from the list.") String colourHex,
            @NotNull @Size(max = 20, message = "At most 20 letters.") String size,
            @Nullable @Positive(message = "The MRP must be more than 0.")
            @DecimalMax(value = "1000000", message = "The MRP can be at most ₹10,00,000.")
            @Digits(integer = 7, fraction = 2, message = "Rupees with at most 2 digits of paise.") BigDecimal mrp) {}

    record Variants(@NotNull @Size(max = 100, message = "At most 100 sizes and colours.") List<@NotNull @Valid VariantText> variants) {}

    record StateText(@NotNull @Pattern(regexp = "draft|live|stopped", message = "Choose draft, on sale or off sale.") String state) {}

    record PhotoText(
            @NotNull @Size(max = 40, message = "At most 40 letters.") String colour,
            @NotBlank(message = "Please say what the photo shows.") @Size(max = 200, message = "At most 200 letters.") String alt) {}

    record VideoText(
            @NotBlank(message = "Please say what the video shows.") @Size(max = 200, message = "At most 200 letters.") String caption) {}

    record ModelText(
            @NotBlank(message = "Please say what the 3D model shows.") @Size(max = 200, message = "At most 200 letters.") String alt) {}

    /** All ids of a list, in their new order. */
    record Sequence(@NotNull List<@NotNull Long> ids) {}

    /**
     * A product chosen to go well with another. "state" is draft, live or stopped: the shop shows it only while it is on
     * sale and can be bought.
     */
    record GoesWithRow(long id, String name, String department, String state, @Nullable Image photo) {}

    /** What goes well with a product, in the order the shop shows it, and how many there may be at most. */
    record GoesWithList(List<GoesWithRow> rows, int most) {}

    record PriceText(
            @NotNull(message = "Please give a price.") @Positive(message = "The price must be more than 0.")
            @DecimalMax(value = "1000000", message = "The price can be at most ₹10,00,000.")
            @Digits(integer = 7, fraction = 2, message = "Rupees with at most 2 digits of paise.") BigDecimal price) {}

    record StockText(
            @Min(value = 0, message = "The stock is a whole number from 0 to 10 lakh.")
            @Max(value = 1_000_000, message = "The stock is a whole number from 0 to 10 lakh.") int left) {}

    /** One size or colour on the stock page. "few" means it is running low or gone: the shop says "only a few left". */
    record StockRow(long variant, long product, String name, String state, String sku, String colour, String size,
            @Nullable BigDecimal mrp, @Nullable BigDecimal price, int left, boolean few) {}

    record StockList(List<StockRow> rows, int total, int page, int pages) {}

    /** "products" are all of the department, "live" those on sale. */
    record DepartmentRow(long id, String slug, String name, int products, int live) {}

    record DepartmentText(@NotNull String name) {}

    record WordLine(long id, String kind, String value, String label, List<String> words) {}

    /** "value" and "label" say whether lines of this kind need them. */
    record WordKind(String code, String name, String help, boolean value, boolean label) {}

    record WordsPage(List<WordLine> lines, List<WordKind> kinds) {}

    record WordText(@NotNull String kind, @NotNull String value, @NotNull String label,
            @NotNull List<@NotNull String> words) {}

    /**
     * How the search reads some words: what it understood, what it corrected, what it left out, and what it finds. "near"
     * means that nothing fits all the words, and the products are the closest ones. "meaning" means that the words alone
     * did not find it all, and the products come closest to what the whole sentence means.
     */
    record Understood(String words, List<String> chips, List<String> repairs, List<String> leftOut, int total,
            boolean near, List<String> products, boolean meaning) {}

    record MissedSearch(String words, String leftOut, int times, Instant last) {}

    record DoneText(@NotBlank String words) {}

    /**
     * Who sells, as the invoices name them: as the GST certificate says, with the owner's accountant. "withoutRate" counts
     * the products on sale without a GST rate: with a GSTIN, their orders cannot be packed until they have one.
     */
    record ShopDetails(String shopName, String legalName, String address, String gstin, String returnAddress,
            String invoicePrefix, int withoutRate) {}

    record ShopDetailsText(
            @NotNull @Size(max = 120, message = "At most 120 letters.") String legalName,
            @NotNull @Size(max = 300, message = "At most 300 letters.") String address,
            @NotNull @Size(max = 30, message = "A GSTIN has 15 letters and digits.") String gstin,
            @NotNull @Size(max = 300, message = "At most 300 letters.") String returnAddress,
            @NotNull @Size(max = 10, message = "Please write 1 to 3 capital letters or digits, such as AZ.") String invoicePrefix) {}

    /**
     * What Amazoo keeps of the price of a thing another seller sells, in percent, or null while the owner has not set
     * it: until then nothing of another seller is on sale.
     */
    record Commission(@Nullable BigDecimal percent) {}

    record CommissionText(
            @Nullable @Positive(message = ShopDetailsDesk.PERCENT) @DecimalMax(value = "99.99", message = ShopDetailsDesk.PERCENT)
            @Digits(integer = 2, fraction = 2, message = ShopDetailsDesk.PERCENT) BigDecimal percent) {}

    /**
     * How shoppers reach a person, as the help page shows it: customer care, and the grievance officer that the
     * e-commerce rules ask for. Each may be empty, and the help page leaves out what is.
     */
    record CareDetails(
            @NotNull @Size(max = 30, message = ShopDetailsDesk.NOT_A_PHONE) String phone,
            @NotNull @Size(max = 120, message = "At most 120 letters.") String email,
            @NotNull @Size(max = 100, message = "At most 100 letters.") String hours,
            @NotNull @Size(max = 80, message = "At most 80 letters.") String officerName,
            @NotNull @Size(max = 80, message = "At most 80 letters.") String officerDesignation,
            @NotNull @Size(max = 30, message = ShopDetailsDesk.NOT_A_PHONE) String officerPhone,
            @NotNull @Size(max = 120, message = "At most 120 letters.") String officerEmail) {}

    /**
     * What the owner copied from the DLT platform: the sender ID (the header), the ID of the business there (the
     * principal entity ID), and the template ID of each text, by its key such as "ORDER_PLACED". Each may be empty.
     */
    record TextRegistrationText(
            @NotNull @Size(max = 20, message = "A sender ID has 3 to 11 capital letters or digits.") String header,
            @NotNull @Size(max = 40, message = "The ID of the business has only digits, most often 19.") String entity,
            @NotNull @Size(max = 50) java.util.Map<String, @NotNull @Size(max = 40,
                    message = "A template ID has only digits, most often 19.") String> templateIds) {}
}

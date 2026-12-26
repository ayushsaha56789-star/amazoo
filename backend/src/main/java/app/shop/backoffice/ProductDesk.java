package app.shop.backoffice;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import app.shop.backoffice.Forms.Image;
import app.shop.backoffice.Forms.LabelText;
import app.shop.backoffice.Forms.ModelRow;
import app.shop.backoffice.Forms.PhotoRow;
import app.shop.backoffice.Forms.PhotoText;
import app.shop.backoffice.Forms.ProductForm;
import app.shop.backoffice.Forms.ProductList;
import app.shop.backoffice.Forms.ProductRow;
import app.shop.backoffice.Forms.ProductText;
import app.shop.backoffice.Forms.SellerChoice;
import app.shop.backoffice.Forms.TagText;
import app.shop.backoffice.Forms.TaxText;
import app.shop.backoffice.Forms.VariantRow;
import app.shop.backoffice.Forms.VariantText;
import app.shop.backoffice.Forms.VideoRow;
import app.shop.catalogue.Catalogue;
import app.shop.catalogue.CatalogueEditor;
import app.shop.catalogue.Category;
import app.shop.catalogue.Product;
import app.shop.catalogue.Product.Label;
import app.shop.catalogue.Product.State;
import app.shop.catalogue.Product.Tag;
import app.shop.catalogue.Product.Tax;
import app.shop.catalogue.Product.Variant;
import app.shop.media.MediaStore;
import app.shop.media.Photo;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.price.Prices;
import app.shop.sellers.Sellers;
import app.shop.settings.Settings;
import app.shop.staff.ActivityLog;
import app.shop.staff.ActivityLog.Change;
import app.shop.stock.Stock;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Products as the people who look after them see them: drafts too, with what is still missing before the sale. */
@Service
class ProductDesk {

    static final int PAGE = 50;
    /** The most letters of the words that say what a 3D model shows. */
    static final int LONGEST_ALT = 200;
    private static final String GONE = "This product does not exist any more.";

    /** The GST rates there are for goods, in percent. */
    static final List<BigDecimal> GST_RATES = Stream.of("0", "0.25", "1.5", "3", "5", "18", "40").map(BigDecimal::new)
            .toList();

    private final Catalogue catalogue;
    private final CatalogueEditor editor;
    private final Prices prices;
    private final Stock stock;
    private final MediaStore media;
    private final Settings settings;
    private final ActivityLog log;
    private final Sellers sellers;

    ProductDesk(Catalogue catalogue, CatalogueEditor editor, Prices prices, Stock stock, MediaStore media,
            Settings settings, ActivityLog log, Sellers sellers) {
        this.catalogue = catalogue;
        this.editor = editor;
        this.prices = prices;
        this.stock = stock;
        this.media = media;
        this.settings = settings;
        this.log = log;
        this.sellers = sellers;
    }

    /** Pages count from 1. A page past the end shows the last one. */
    /** "seller" keeps the products of one row of seller, for the shop's own staff. */
    ProductList list(Scope scope, String words, @Nullable String state, @Nullable Long department,
            @Nullable Long seller, boolean few, int page) {
        var products = catalogue.all(words, state(state), department, scope.seller() != null ? scope.seller() : seller);
        var variants = products.stream().flatMap(p -> p.activeVariants().stream()).map(Variant::id).toList();
        var price = prices.now(variants);
        var left = stock.left(variants);
        if (few) {
            products = products.stream().filter(p -> fewLeft(p, left)).toList();
        }
        int pages = Math.max(1, (products.size() + PAGE - 1) / PAGE);
        int at = Math.clamp(page, 1, pages);
        var shown = products.subList((at - 1) * PAGE, Math.min(products.size(), at * PAGE));
        var sellers = catalogue.sellers();
        long shop = catalogue.shopSeller();
        boolean registered = registered();
        var photos = media.photos(shown.stream().flatMap(p -> p.photos().stream().limit(1)).map(Product.Photo::media).toList());
        var rows = shown.stream().map(p -> {
            var first = p.photos().stream().findFirst()
                    .flatMap(f -> Optional.ofNullable(photos.get(f.media())).map(m -> image(m, f.alt())));
            var active = p.activeVariants();
            var from = active.stream().map(v -> price.get(v.id())).filter(Objects::nonNull).min(BigDecimal::compareTo);
            int stocked = active.stream().mapToInt(v -> left.getOrDefault(v.id(), 0)).sum();
            return new ProductRow(p.id(), p.name(), p.category().name(), code(p.state()), first.orElse(null), active.size(),
                    from.orElse(null), stocked, fewLeft(p, left), missing(p, price, registered || p.seller() != shop),
                    sellers.getOrDefault(p.seller(), ""), notOnSale(p));
        }).toList();
        // the shop's own staff may keep the products of one seller; a seller sees only its own
        var choices = scope.seller() != null || sellers.size() < 2 ? List.<SellerChoice>of()
                : sellers.entrySet().stream().map(e -> new SellerChoice(e.getKey(), e.getValue())).toList();
        return new ProductList(rows, products.size(), at, pages, choices);
    }

    ProductForm form(Scope scope, long id) {
        var p = product(scope, id);
        var ids = p.activeVariants().stream().map(Variant::id).toList();
        var price = prices.now(ids);
        var left = stock.left(ids);
        var posters = p.videos().stream().map(Product.Video::poster);
        var photos = media.photos(Stream.concat(p.photos().stream().map(Product.Photo::media), posters).toList());
        var videos = media.videos(p.videos().stream().map(Product.Video::media).toList());
        var variantRows = p.activeVariants().stream().map(v -> new VariantRow(v.id(), v.sku(), v.colour(), v.colourHex(),
                v.size(), v.mrp(), price.get(v.id()), left.getOrDefault(v.id(), 0))).toList();
        var photoRows = p.photos().stream().filter(f -> photos.containsKey(f.media()))
                .map(f -> new PhotoRow(f.id(), f.colour(), f.alt(), image(photos.get(f.media()), f.alt()))).toList();
        var videoRows = p.videos().stream().filter(v -> videos.containsKey(v.media()) && photos.containsKey(v.poster()))
                .map(v -> {
                    var film = videos.get(v.media());
                    return new VideoRow(v.id(), v.caption(), film.id(), film.seconds(), film.widths(),
                            image(photos.get(v.poster()), v.caption()));
                }).toList();
        var model = p.model() == null ? null : media.models(List.of(p.model().media())).get(p.model().media());
        var modelRow = model == null ? null : new ModelRow(model.id(), p.model().alt(), model.bytes(), model.variants());
        return new ProductForm(p.id(), p.slug(), code(p.state()), text(p), variantRows, photoRows, videoRows, modelRow,
                missing(p, price, registered(p)), media.canFilm(), catalogue.sellers().getOrDefault(p.seller(), ""),
                notOnSale(p));
    }

    /**
     * An empty form for a new product. The maker and customer care are those of the product changed last, because they
     * are mostly the same for a whole shop; what is on the product itself starts empty.
     */
    ProductText fresh(Scope scope) {
        var departments = catalogue.categories();
        if (departments.isEmpty()) {
            throw new Refused("department", "Please add a department first.");
        }
        // a seller starts from its own products only: the maker and customer care of others are not theirs
        var last = catalogue.lastChanged(scope.seller());
        var department = last.map(p -> p.category().id()).orElse(departments.getFirst().id());
        var l = last.map(Product::label).orElse(null);
        var label = new LabelText("", "", "", l == null ? "maker" : l.makerRole(), l == null ? "" : l.makerName(),
                l == null ? "" : l.makerAddress(), null, "", l == null ? "" : l.careName(),
                l == null ? "" : l.careAddress(), l == null ? "" : l.carePhone(), l == null ? "" : l.careEmail());
        return new ProductText(0, department, "", "", List.of(), 2, 7, label, new TaxText("", null), List.of());
    }

    @Transactional
    ProductForm create(Scope scope, ProductText text) {
        var plain = plain(text);
        long id = editor.create(plain, scope.seller());
        log.write("product", id, "Added the product “" + plain.name() + "”.");
        return form(scope, id);
    }

    @Transactional
    ProductForm change(Scope scope, long id, ProductText text) {
        var before = product(scope, id);
        var plain = plain(text);
        var changes = changes(before, plain);
        if (changes.isEmpty() && before.version() == text.version()) {
            return form(scope, id);
        }
        editor.change(id, text.version(), plain);
        log.write("product", id, "Changed the product “" + plain.name() + "”.", changes);
        return form(scope, id);
    }

    /** The MRP may not fall below the price a size has now: the price has to come down first. */
    @Transactional
    ProductForm variants(Scope scope, long id, List<VariantText> lines) {
        var before = product(scope, id);
        var price = prices.now(before.variants().stream().map(Variant::id).toList());
        var edits = new ArrayList<CatalogueEditor.Edit>();
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var old = before.variants().stream().filter(v -> line.id() != 0 ? v.id() == line.id()
                    : v.colour().equalsIgnoreCase(line.colour().strip()) && v.size().equalsIgnoreCase(line.size().strip()))
                    .findFirst();
            var now = old.map(v -> price.get(v.id())).orElse(null);
            if (line.mrp() != null && now != null && now.compareTo(line.mrp()) > 0) {
                throw new Refused("variants[" + i + "].mrp", "The MRP cannot be below the price of " + Phrases.rupees(now)
                        + ". Please lower the price first.");
            }
            edits.add(new CatalogueEditor.Edit(line.id(), line.sku(), line.colour(), line.colourHex(), line.size(), line.mrp()));
        }
        editor.variants(id, edits);
        var after = product(scope, id);
        var changes = new ArrayList<Change>();
        var was = new HashMap<Long, Variant>();
        before.activeVariants().forEach(v -> was.put(v.id(), v));
        for (var v : after.activeVariants()) {
            var old = was.remove(v.id());
            var then = old == null ? "" : about(old);
            if (!then.equals(about(v))) {
                changes.add(new Change("Size or colour", then, about(v)));
            }
        }
        was.values().forEach(v -> changes.add(new Change("Size or colour", about(v), "")));
        if (!changes.isEmpty()) {
            log.write("product", id, "Changed the sizes and colours of “" + after.name() + "”.", changes);
        }
        return form(scope, id);
    }

    /** Only a product that has everything the law and the shoppers need goes on sale. */
    @Transactional
    ProductForm state(Scope scope, long id, String code) {
        var p = product(scope, id);
        var to = state(code);
        if (to == null || to == p.state()) {
            return form(scope, id);
        }
        if (to == State.LIVE) {
            var missing = missing(p, prices.now(p.activeVariants().stream().map(Variant::id).toList()), registered(p));
            if (!missing.isEmpty()) {
                throw new Refused("state", "Before it can go on sale, it needs " + Phrases.list(missing) + ".");
            }
        }
        editor.state(id, to);
        var sentence = switch (to) {
            case LIVE -> "Put “" + p.name() + "” on sale.";
            case STOPPED -> "Took “" + p.name() + "” off sale.";
            case DRAFT -> "Made “" + p.name() + "” a draft again.";
        };
        log.write("product", id, sentence, List.of(new Change("State", Phrases.state(p.state()), Phrases.state(to))));
        return form(scope, id);
    }

    /** Before a long upload, so a person learns at once that the product is gone. */
    void exists(Scope scope, long id) {
        product(scope, id);
    }

    @Transactional
    ProductForm addPhoto(Scope scope, long id, Photo photo, String colour, String alt) {
        var p = product(scope, id);
        var plainColour = colour(p, colour);
        var plainAlt = alt.isBlank() ? (plainColour.isEmpty() ? p.name() : p.name() + ", " + plainColour) : alt.strip();
        if (plainAlt.length() > 200) {
            throw new Refused("alt", "At most 200 letters.");
        }
        editor.addPhoto(id, photo.id(), plainColour, plainAlt);
        log.write("product", id, "Added a photo to “" + p.name() + "”.");
        return form(scope, id);
    }

    @Transactional
    ProductForm changePhoto(Scope scope, long id, long photo, PhotoText text) {
        var p = product(scope, id);
        var old = p.photos().stream().filter(f -> f.id() == photo).findFirst()
                .orElseThrow(() -> new NotFound("This photo is not there any more."));
        var plainColour = colour(p, text.colour());
        editor.changePhoto(id, photo, plainColour, text.alt());
        var changes = new ArrayList<Change>();
        differ(changes, "Colour", old.colour(), plainColour);
        differ(changes, "What it shows", old.alt(), text.alt().strip());
        if (!changes.isEmpty()) {
            log.write("product", id, "Changed a photo of “" + p.name() + "”.", changes);
        }
        return form(scope, id);
    }

    /** The last photo of a product on sale stays: the shop never shows a product without one. */
    @Transactional
    ProductForm removePhoto(Scope scope, long id, long photo) {
        var p = product(scope, id);
        if (p.state() == State.LIVE && p.photos().size() == 1 && p.photos().getFirst().id() == photo) {
            throw new Refused("photo", "A product on sale needs at least one photo. Please add another one first,"
                    + " or take the product off sale.");
        }
        editor.removePhoto(id, photo);
        log.write("product", id, "Removed a photo from “" + p.name() + "”.");
        return form(scope, id);
    }

    @Transactional
    ProductForm orderPhotos(Scope scope, long id, List<Long> photos) {
        var p = product(scope, id);
        editor.orderPhotos(id, photos);
        log.write("product", id, "Changed the order of the photos of “" + p.name() + "”.");
        return form(scope, id);
    }

    @Transactional
    ProductForm addVideo(Scope scope, long id, UUID video, UUID poster, String caption) {
        var p = product(scope, id);
        var plain = caption.isBlank() ? p.name() : caption.strip();
        if (plain.length() > 200) {
            throw new Refused("caption", "At most 200 letters.");
        }
        editor.addVideo(id, video, poster, plain);
        log.write("product", id, "Added a video to “" + p.name() + "”.");
        return form(scope, id);
    }

    @Transactional
    ProductForm changeVideo(Scope scope, long id, long video, String caption) {
        var p = product(scope, id);
        var old = p.videos().stream().filter(v -> v.id() == video).findFirst()
                .orElseThrow(() -> new NotFound("This video is not there any more."));
        editor.changeVideo(id, video, caption);
        if (!old.caption().equals(caption.strip())) {
            log.write("product", id, "Changed a video of “" + p.name() + "”.",
                    List.of(new Change("What it shows", old.caption(), caption.strip())));
        }
        return form(scope, id);
    }

    @Transactional
    ProductForm removeVideo(Scope scope, long id, long video) {
        var p = product(scope, id);
        editor.removeVideo(id, video);
        log.write("product", id, "Removed a video from “" + p.name() + "”.");
        return form(scope, id);
    }

    @Transactional
    ProductForm orderVideos(Scope scope, long id, List<Long> videos) {
        var p = product(scope, id);
        editor.orderVideos(id, videos);
        log.write("product", id, "Changed the order of the videos of “" + p.name() + "”.");
        return form(scope, id);
    }

    /** A new 3D model, in place of the one the product had. The words say what it shows; empty, the product's name. */
    @Transactional
    ProductForm setModel(Scope scope, long id, UUID model, String alt) {
        var p = product(scope, id);
        var plain = alt.isBlank() ? "3D model of " + p.name() : alt.strip();
        if (plain.length() > LONGEST_ALT) {
            throw new Refused("alt", "At most 200 letters.");
        }
        editor.setModel(id, model, plain);
        log.write("product", id, (p.model() == null ? "Added a 3D model to “" : "Changed the 3D model of “") + p.name()
                + "”.");
        return form(scope, id);
    }

    @Transactional
    ProductForm changeModel(Scope scope, long id, String alt) {
        var p = product(scope, id);
        var old = p.model();
        if (old == null) {
            throw new NotFound("This 3D model is not there any more.");
        }
        editor.changeModel(id, alt);
        if (!old.alt().equals(alt.strip())) {
            log.write("product", id, "Changed the 3D model of “" + p.name() + "”.",
                    List.of(new Change("What it shows", old.alt(), alt.strip())));
        }
        return form(scope, id);
    }

    @Transactional
    ProductForm removeModel(Scope scope, long id) {
        var p = product(scope, id);
        editor.removeModel(id);
        log.write("product", id, "Removed the 3D model from “" + p.name() + "”.");
        return form(scope, id);
    }

    /**
     * What a product still needs before it can go on sale, in a few words each. Empty when it is ready. A shop with a
     * GSTIN ("registered") needs the GST rate too: no tax invoice may lack it.
     */
    static List<String> missing(Product p, Map<Long, BigDecimal> price, boolean registered) {
        var out = new ArrayList<String>();
        var active = p.activeVariants();
        var l = p.label();
        if (p.summary().isBlank()) {
            out.add("a description");
        }
        if (active.isEmpty()) {
            out.add("at least one size or colour");
        }
        if (active.stream().anyMatch(v -> v.mrp() == null)) {
            out.add("the MRP of each size");
        }
        if (active.stream().anyMatch(v -> !price.containsKey(v.id()))) {
            out.add("a price for each size");
        }
        if (active.stream().anyMatch(v -> v.mrp() != null && price.containsKey(v.id())
                && price.get(v.id()).compareTo(v.mrp()) > 0)) {
            out.add("prices no higher than the MRP");
        }
        if (p.photos().isEmpty()) {
            out.add("a photo");
        }
        if (l.countryOfOrigin().isBlank()) {
            out.add("the country of origin");
        }
        if (l.commonName().isBlank()) {
            out.add("the common name");
        }
        if (l.netQuantity().isBlank()) {
            out.add("the net quantity");
        }
        if (l.makerName().isBlank() || l.makerAddress().isBlank()) {
            out.add("the name and address of the " + l.makerRole());
        }
        if (l.careName().isBlank() || l.careAddress().isBlank() || l.carePhone().isBlank() || l.careEmail().isBlank()) {
            out.add("the customer care name, address, phone and email");
        }
        if (registered && p.tax().gstRate() == null) {
            out.add("the GST rate");
        }
        return out;
    }

    /** Whether the shop has a GSTIN, so that its invoices are tax invoices. */
    private boolean registered() {
        return !settings.seller().gstin().isBlank();
    }

    /** Whether the invoices of this product are tax invoices: always for another seller, who applied with a GSTIN. */
    private boolean registered(Product p) {
        return p.seller() != catalogue.shopSeller() || registered();
    }

    /**
     * Why a product that was put on sale is not on sale all the same, in a few words; null when it is, or when it was
     * not put on sale. Only the products of other sellers wait like this, the shop's own never do.
     */
    private @Nullable String notOnSale(Product p) {
        if (p.state() != State.LIVE || p.sells()) {
            return null;
        }
        if (settings.commission().isEmpty()) {
            return settings.shopName() + " has not set its commission yet, so nothing of other sellers is on sale. It"
                    + " goes on sale by itself once it is set.";
        }
        if (!sellers.stopped(p.seller()) && !sellers.reachable(p.seller())) {
            return "Shoppers cannot see yet how to reach its seller, so it is not on sale. It goes on sale by itself once"
                    + " the seller writes it on their page.";
        }
        return "Its seller is stopped, so it is not on sale.";
    }

    private boolean fewLeft(Product p, Map<Long, Integer> left) {
        return p.activeVariants().stream().anyMatch(v -> left.getOrDefault(v.id(), 0) < settings.mostOfOne());
    }

    /** Somebody else's product is not found, as if it were not there: a seller learns nothing of the others. */
    private Product product(Scope scope, long id) {
        return catalogue.product(id).filter(scope::has).orElseThrow(() -> new NotFound(GONE));
    }

    /** A colour of a photo is one of the colours of the product, written as the product writes it, or none. */
    private static String colour(Product p, String colour) {
        var wanted = colour.strip();
        if (wanted.isEmpty()) {
            return "";
        }
        return p.activeVariants().stream().map(Variant::colour).filter(c -> c.equalsIgnoreCase(wanted)).findFirst()
                .orElseThrow(() -> new Refused("colour", "Please choose one of the colours of this product, or none."));
    }

    private CatalogueEditor.Text plain(ProductText t) {
        if (catalogue.categories().stream().noneMatch(c -> c.id() == t.department())) {
            throw new Refused("department", "Please choose a department.");
        }
        var l = t.label();
        var label = new Label(l.countryOfOrigin().strip(), l.commonName().strip(), l.netQuantity().strip(), l.makerRole(),
                l.makerName().strip(), l.makerAddress().strip(), l.unitAmount(), l.unitName().strip(), l.careName().strip(),
                l.careAddress().strip(), l.carePhone().strip(), l.careEmail().strip().toLowerCase(Locale.ROOT));
        var tags = t.tags().stream().map(g -> new Tag(g.kind(), g.value().strip().toLowerCase(Locale.ROOT))).distinct().toList();
        var rate = t.tax().gstRate();
        if (rate != null && GST_RATES.stream().noneMatch(r -> r.compareTo(rate) == 0)) {
            throw new Refused("tax.gstRate", "Please choose one of the GST rates of the list.");
        }
        var tax = new Tax(t.tax().hsn().strip(), rate);
        return new CatalogueEditor.Text(t.department(), t.name().strip(), t.summary().strip(),
                t.facts().stream().map(String::strip).toList(), t.dispatchDays(), t.returnDays(), label, tax, tags);
    }

    private static ProductText text(Product p) {
        var l = p.label();
        return new ProductText(p.version(), p.category().id(), p.name(), p.summary(), p.facts(), p.dispatchDays(),
                p.returnDays(), new LabelText(l.countryOfOrigin(), l.commonName(), l.netQuantity(), l.makerRole(),
                        l.makerName(), l.makerAddress(), l.unitAmount(), l.unitName(), l.careName(), l.careAddress(),
                        l.carePhone(), l.careEmail()),
                new TaxText(p.tax().hsn(), p.tax().gstRate()),
                p.tags().stream().map(t -> new TagText(t.kind(), t.value())).toList());
    }

    /** What is different, field by field, in words a person understands. */
    private List<Change> changes(Product p, CatalogueEditor.Text t) {
        var out = new ArrayList<Change>();
        var a = p.label();
        var b = t.label();
        differ(out, "Name", p.name(), t.name());
        differ(out, "Department", p.category().name(), catalogue.categories().stream().filter(c -> c.id() == t.category())
                .map(Category::name).findFirst().orElse(""));
        differ(out, "Description", Phrases.brief(p.summary()), Phrases.brief(t.summary()));
        differ(out, "Short facts", Phrases.brief(String.join("; ", p.facts())), Phrases.brief(String.join("; ", t.facts())));
        differ(out, "Dispatch within", p.dispatchDays() + " days", t.dispatchDays() + " days");
        differ(out, "Returns within", p.returnDays() + " days", t.returnDays() + " days");
        differ(out, "Country of origin", a.countryOfOrigin(), b.countryOfOrigin());
        differ(out, "Common name", a.commonName(), b.commonName());
        differ(out, "Net quantity", a.netQuantity(), b.netQuantity());
        differ(out, "Unit price per", unit(a), unit(b));
        differ(out, "Maker, packer or importer", a.makerRole() + ": " + a.makerName(), b.makerRole() + ": " + b.makerName());
        differ(out, "Their address", Phrases.brief(a.makerAddress()), Phrases.brief(b.makerAddress()));
        differ(out, "Customer care", a.careName(), b.careName());
        differ(out, "Customer care address", Phrases.brief(a.careAddress()), Phrases.brief(b.careAddress()));
        differ(out, "Customer care phone", a.carePhone(), b.carePhone());
        differ(out, "Customer care email", a.careEmail(), b.careEmail());
        differ(out, "HSN code", p.tax().hsn(), t.tax().hsn());
        differ(out, "GST rate", rate(p.tax()), rate(t.tax()));
        differ(out, "Tags", tags(p.tags()), tags(t.tags()));
        return out;
    }

    /** "18%", or empty while there is none. */
    private static String rate(Tax tax) {
        return tax.gstRate() == null ? "" : tax.gstRate().stripTrailingZeros().toPlainString() + "%";
    }

    private static String unit(Label l) {
        return l.unitAmount() == null ? "" : l.unitAmount().stripTrailingZeros().toPlainString() + " " + l.unitName();
    }

    private static String tags(Collection<Tag> tags) {
        return String.join(", ", tags.stream().map(t -> t.kind() + ": " + t.value()).sorted().toList());
    }

    private static void differ(List<Change> out, String what, String before, String after) {
        if (!before.equals(after)) {
            out.add(new Change(what, before, after));
        }
    }

    /** "Yellow M · SKU KU-YEL-M · MRP ₹999". */
    private static String about(Variant v) {
        var kind = (v.colour() + " " + v.size()).strip();
        return (kind.isEmpty() ? "One kind" : kind) + " · SKU " + v.sku() + " · MRP " + Phrases.rupees(v.mrp());
    }

    static Image image(Photo photo, String alt) {
        return new Image(photo.id(), alt, photo.tone(), photo.width(), photo.height(), photo.widths());
    }

    static String code(State state) {
        return state.name().toLowerCase(Locale.ROOT);
    }

    static @Nullable State state(@Nullable String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        return switch (code) {
            case "draft" -> State.DRAFT;
            case "live" -> State.LIVE;
            case "stopped" -> State.STOPPED;
            default -> throw new Refused("state", "Choose draft, on sale or off sale.");
        };
    }
}

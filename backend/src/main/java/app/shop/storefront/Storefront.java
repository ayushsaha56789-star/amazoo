package app.shop.storefront;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import app.shop.cart.Carts;
import app.shop.catalogue.Catalogue;
import app.shop.catalogue.Category;
import app.shop.catalogue.Product;
import app.shop.coupon.Coupons;
import app.shop.delivery.Area;
import app.shop.delivery.Delivery;
import app.shop.media.MediaStore;
import app.shop.media.Photo;
import app.shop.media.Video;
import app.shop.orders.Orders;
import app.shop.payments.Payments;
import app.shop.platform.NotFound;
import app.shop.price.Prices;
import app.shop.search.Ask;
import app.shop.search.Found.Hit;
import app.shop.search.Search;
import app.shop.sellers.SellerRatings;
import app.shop.sellers.Sellers;
import app.shop.settings.Settings;
import app.shop.stock.Stock;
import app.shop.storefront.Views.Arrival;
import app.shop.storefront.Views.Card;
import app.shop.storefront.Views.CartCoupon;
import app.shop.storefront.Views.CartLine;
import app.shop.storefront.Views.CartPage;
import app.shop.storefront.Views.CartTotal;
import app.shop.storefront.Views.Choice;
import app.shop.storefront.Views.Clip;
import app.shop.storefront.Views.Colour;
import app.shop.storefront.Views.Department;
import app.shop.storefront.Views.Help;
import app.shop.storefront.Views.LabelLine;
import app.shop.storefront.Views.Model;
import app.shop.storefront.Views.Money;
import app.shop.storefront.Views.Picture;
import app.shop.storefront.Views.Place;
import app.shop.storefront.Views.PricePoint;
import app.shop.storefront.Views.ProductPage;
import app.shop.storefront.Views.Reel;
import app.shop.storefront.Views.Reels;
import app.shop.storefront.Views.SellerPage;
import app.shop.storefront.Views.SellerRating;
import app.shop.storefront.Views.ShopInfo;
import app.shop.storefront.Views.SoldBy;
import app.shop.storefront.Views.Stand;
import app.shop.storefront.Views.Wall;
import app.shop.storefront.Views.WishRow;
import app.shop.storefront.Views.WishlistPage;
import app.shop.wishlist.Wishes;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** Puts the pages of the shop together. It asks the other modules and keeps nothing itself. */
@Service
class Storefront {

    static final int WALL = 24;
    static final int REELS = 12;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH);
    private static final DateTimeFormatter LABEL = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH);

    private final Catalogue catalogue;
    private final Prices prices;
    private final Stock stock;
    private final Delivery delivery;
    private final MediaStore media;
    private final Settings settings;
    private final Search search;
    private final Carts carts;
    private final Wishes wishes;
    private final Orders orders;
    private final Payments payments;
    private final Coupons coupons;
    private final Sellers sellers;
    private final SellerRatings ratings;

    /** No money, to the paisa, as prices are kept. */
    private static final BigDecimal NOTHING = BigDecimal.ZERO.setScale(2);

    /**
     * A cart with its prices, and the things of it that an order would take now: "lines", which cost "items" and
     * "delivery" together. "arrivesOn" is the day the last of them arrives, and is not said while nothing can be sent.
     * "coupon" is the code of the coupon of the cart when it takes something off: "discount" is what it takes off the
     * items, and the lines have their shares of it.
     */
    record Priced(CartPage page, List<Orders.Line> lines, BigDecimal items, BigDecimal delivery,
            @Nullable LocalDate arrivesOn, @Nullable String coupon, BigDecimal discount) {}

    Storefront(Catalogue catalogue, Prices prices, Stock stock, Delivery delivery, MediaStore media, Settings settings,
            Search search, Carts carts, Wishes wishes, Orders orders, Payments payments, Coupons coupons,
            Sellers sellers, SellerRatings ratings) {
        this.catalogue = catalogue;
        this.prices = prices;
        this.stock = stock;
        this.delivery = delivery;
        this.media = media;
        this.settings = settings;
        this.search = search;
        this.carts = carts;
        this.wishes = wishes;
        this.orders = orders;
        this.payments = payments;
        this.coupons = coupons;
        this.sellers = sellers;
        this.ratings = ratings;
    }

    ShopInfo shop(@Nullable String pin) {
        return new ShopInfo(settings.shopName(), text(settings.deliveryCharge()), text(settings.freeDeliveryFrom()),
                text(settings.cashLimit()), settings.mostOfOne(), place(delivery.areaOrHome(pin)),
                catalogue.departments().stream().map(Storefront::department).toList(), settings.searchExamples(),
                !videos(null, 0, pin).reels().isEmpty(), payments.on());
    }

    Place place(String pin) {
        return place(delivery.area(pin));
    }

    Help help() {
        var seller = settings.seller();
        var care = settings.care();
        return new Help(seller.legalName().isEmpty() ? settings.shopName() : seller.legalName(), seller.address(),
                seller.gstin(), care.phone(), care.email(), care.hours(), care.officerName(), care.officerDesignation(),
                care.officerPhone(), care.officerEmail());
    }

    Wall wall(Ask ask, @Nullable String pin) {
        if (ask.department() != null && catalogue.category(ask.department()).isEmpty()) {
            throw new NotFound("This department is not here any more.");
        }
        var found = search.find(ask);
        return new Wall(cards(found.hits(), delivery.areaOrHome(pin)), found.total() > ask.from() + found.hits().size(),
                found.total(), found.near(), found.chips(), found.repairs(), found.leftOut(), found.filters(),
                found.meaning());
    }

    ProductPage product(String slug, @Nullable String pin) {
        var p = catalogue.live(slug).orElseThrow(() -> new NotFound("This product is not in the shop any more."));
        var facts = facts(List.of(p));
        var area = delivery.areaOrHome(pin);
        var sellable = facts.sellable(p);
        if (sellable.isEmpty()) {
            throw new NotFound("This product is not in the shop any more.");
        }
        var choices = sellable.stream().map(v -> choice(p, v, facts)).toList();
        var colours = new LinkedHashMap<String, Colour>();
        for (var v : sellable) {
            colours.computeIfAbsent(v.colour(), name -> new Colour(name, v.colourHex(),
                    choices.stream().filter(c -> c.colour().equals(name)).allMatch(Choice::soldOut),
                    facts.pictures(p, name)));
        }
        var sizes = sellable.stream().map(Product.Variant::size).filter(s -> !s.isEmpty()).distinct().toList();
        return new ProductPage(p.slug(), p.name(), p.summary(), department(p.category()), List.copyOf(colours.values()),
                sizes, choices, p.facts(), p.returnDays(), label(p.label()), arrival(area, p.dispatchDays()), place(area),
                facts.clips(p), model(p, colours.keySet()), soldBy(p.seller()));
    }

    /** The product's 3D model, if it has one, with those of its colours that the model can show. */
    private @Nullable Model model(Product p, Collection<String> colours) {
        var m = p.model();
        var stored = m == null ? null : media.models(List.of(m.media())).get(m.media());
        if (m == null || stored == null) {
            return null;
        }
        return new Model(stored.id(), m.alt(), stored.bytes(),
                stored.variants().stream().filter(colours::contains).toList());
    }

    /**
     * Who sells a product, as its page says it: the shop itself, with no number, whose details are on the help page; or
     * another seller, with the town and state their parcels come from, the number of their own page and their rating.
     */
    private SoldBy soldBy(long seller) {
        if (seller == catalogue.shopSeller()) {
            return new SoldBy(null, settings.shopName(), "", null);
        }
        return new SoldBy(seller, catalogue.sellers().getOrDefault(seller, ""),
                sellers.places().getOrDefault(seller, ""), rating(seller));
    }

    /**
     * What a shopper reads of another seller, as the e-commerce rules ask: their names, the address their parcels come
     * from, their GSTIN and Udyam number, customer care, website and grievance officer, and since when they sell here.
     * Never anything of the shoppers who bought from them.
     */
    SellerPage seller(long id) {
        var s = sellers.shown(id).orElseThrow(() -> new NotFound("There is no such seller on the shop."));
        var c = s.contact();
        return new SellerPage(s.seller(), s.shownName(), s.businessName(),
                s.address() + ", " + s.town() + ", " + s.state() + " " + s.pin(), s.gstin(), c.udyam(), c.carePhone(),
                c.careEmail(), c.website(), c.officerName(), c.officerDesignation(), c.officerPhone(), c.officerEmail(),
                s.since() == null ? null : LocalDate.ofInstant(s.since(), Delivery.INDIA), s.selling(),
                rating(id));
    }

    private SellerRating rating(long seller) {
        var r = ratings.of(seller);
        return new SellerRating(r.ratings(), r.average());
    }

    Reels videos(@Nullable String start, int from, @Nullable String pin) {
        var filmed = new ArrayList<>(catalogue.filmed());
        if (start != null) {
            catalogue.live(start).ifPresent(p -> Collections.rotate(filmed, -Math.max(0, filmed.indexOf(p.id()))));
        }
        var products = catalogue.products(filmed.stream().skip(from).limit(REELS).toList());
        var facts = facts(products);
        var area = delivery.areaOrHome(pin);
        var reels = new ArrayList<Reel>();
        for (var p : products) {
            var clip = facts.clips(p).stream().findFirst();
            var variant = facts.sellable(p).stream().min(Comparator.comparing(v -> facts.left(v) == 0));
            if (clip.isPresent() && variant.isPresent()) {
                reels.add(new Reel(clip.get(), card(p, variant.get(), facts, area)));
            }
        }
        return new Reels(reels, filmed.size() > from + REELS);
    }

    /** The cart of a guest. Somebody who has not put anything in yet has none. */
    CartPage cart(@Nullable UUID owner, @Nullable String pin) {
        return owner == null ? priced(new Carts.Cart(0, List.of(), null), pin, Map.of(), null).page()
                : cart(owner, carts.of(owner), pin);
    }

    /** The cart of a browser. What its own orders hold while they wait for their code is still there for it to buy. */
    CartPage cart(UUID owner, Carts.Cart cart, @Nullable String pin) {
        return priced(cart, pin, orders.holding(owner), owner).page();
    }

    /**
     * A cart with today's prices and stock. A thing that is sold out or not sold any more stays in it, so its owner
     * sees what happened, but it is not counted; of a thing with fewer left, only those are counted. "own" is what the
     * shopper's waiting orders hold, by variant: for them, that is left as well. The coupon of the cart takes its part
     * off each thing that is counted, when it takes something off; "owner" is the cart's, whose waiting orders do not
     * use it up.
     */
    Priced priced(Carts.Cart cart, @Nullable String pin, Map<Long, Integer> own, @Nullable UUID owner) {
        var products = catalogue.products(List.copyOf(catalogue.productsOf(cart.lines().stream().map(Carts.Line::variant).toList())));
        var facts = facts(products);
        var kinds = new HashMap<Long, Product>();
        products.forEach(p -> p.variants().forEach(v -> kinds.put(v.id(), p)));
        int most = settings.mostOfOne();
        var names = catalogue.sellers();
        long shop = catalogue.shopSeller();
        var lines = new ArrayList<CartLine>();
        var ordered = new ArrayList<Orders.Line>();
        var items = BigDecimal.ZERO;
        int count = 0;
        int dispatchDays = -1;
        for (var line : cart.lines()) {
            var p = kinds.get(line.variant());
            if (p == null) {
                continue;
            }
            var v = p.variants().stream().filter(x -> x.id() == line.variant()).findFirst().orElseThrow();
            var price = p.onSale() && v.active() ? facts.prices().get(v.id()) : null;
            int left = price == null ? 0 : facts.left(v) + own.getOrDefault(v.id(), 0);
            var stand = price == null ? Stand.STOPPED
                    : left == 0 ? Stand.SOLD_OUT : left < line.quantity() ? Stand.FEW : Stand.OK;
            int counted = Math.min(line.quantity(), left);
            var each = price == null ? line.price() : price;
            var sum = each.multiply(BigDecimal.valueOf(counted));
            items = items.add(sum);
            count += line.quantity();
            if (counted > 0) {
                dispatchDays = Math.max(dispatchDays, p.dispatchDays());
                ordered.add(new Orders.Line(v.id(), p.slug(), p.name(), v.colour(), v.size(), v.sku(), counted, each,
                        p.returnDays(), NOTHING));
            }
            lines.add(new CartLine(v.id(), p.slug(), p.name(), v.colour(), v.size(),
                    facts.pictures(p, v.colour()).stream().findFirst().orElse(null), line.quantity(), Math.min(most, left),
                    text(each), text(sum), price == null || price.compareTo(line.price()) == 0 ? null : text(line.price()),
                    left > 0 && left < most ? left : null, stand,
                    p.seller() == shop ? null : names.getOrDefault(p.seller(), null)));
        }
        var door = prices.atTheDoor(items);
        var free = settings.freeDeliveryFrom();
        var judged = coupons.judge(cart.coupon(), door.items(), owner);
        var off = judged.filter(Coupons.Judged::counts).map(Coupons.Judged::off).orElse(NOTHING);
        if (off.signum() > 0) {
            var shares = Coupons.share(
                    ordered.stream().map(l -> l.price().multiply(BigDecimal.valueOf(l.quantity()))).toList(), off);
            for (int i = 0; i < ordered.size(); i++) {
                ordered.set(i, ordered.get(i).discounted(shares.get(i)));
            }
        }
        var pays = door.door().subtract(off);
        var total = new CartTotal(text(door.items()), text(door.delivery()), text(pays), text(free),
                door.delivery().signum() > 0 ? text(free.subtract(items)) : null, text(settings.cashLimit()),
                pays.compareTo(settings.cashLimit()) > 0, judged.map(this::coupon).orElse(null));
        var area = delivery.areaOrHome(pin);
        var arrives = dispatchDays < 0 ? null : delivery.arrives(area, dispatchDays);
        var page = new CartPage(cart.version(), count, lines, total, arrives == null ? null : arrival(arrives),
                place(area));
        return new Priced(page, ordered, door.items(), door.delivery(), arrives,
                off.signum() > 0 ? judged.orElseThrow().coupon().code() : null, off);
    }

    /** The coupon of a cart, as its page shows it. */
    private CartCoupon coupon(Coupons.Judged judged) {
        return new CartCoupon(judged.coupon().code(), coupons.rules(judged.coupon()),
                judged.counts() ? text(judged.off()) : null, judged.why());
    }

    /** The first photo of each thing in its colour, such as for the things of an order. */
    Map<Long, Picture> pictures(Collection<Long> variants) {
        var products = catalogue.products(List.copyOf(catalogue.productsOf(List.copyOf(variants))));
        var facts = facts(products);
        var pictures = new HashMap<Long, Picture>();
        for (var p : products) {
            for (var v : p.variants()) {
                if (variants.contains(v.id())) {
                    facts.pictures(p, v.colour()).stream().findFirst().ifPresent(x -> pictures.put(v.id(), x));
                }
            }
        }
        return pictures;
    }

    /** A day, with its name and as it is written out. */
    Arrival arrival(LocalDate date) {
        return new Arrival(date, DAY.format(date), LABEL.format(date));
    }

    /** The wishlist of a guest. Somebody who has not saved anything yet has none. */
    WishlistPage wishlist(@Nullable UUID owner) {
        return wishlist(owner == null ? new Wishes.Wishlist(0, List.of()) : wishes.of(owner));
    }

    /**
     * A wishlist with today's prices and stock, each thing with what changed since it was saved. A thing that is not
     * sold any more stays, so that its owner sees what happened.
     */
    WishlistPage wishlist(Wishes.Wishlist list) {
        var products = catalogue.products(list.wishes().stream().map(Wishes.Wish::product).distinct().toList());
        var facts = facts(products);
        var byId = new HashMap<Long, Product>();
        products.forEach(p -> byId.put(p.id(), p));
        int most = settings.mostOfOne();
        var rows = new ArrayList<WishRow>();
        for (var wish : list.wishes()) {
            var p = byId.get(wish.product());
            if (p == null) {
                continue;
            }
            var kinds = !p.onSale() ? List.<Product.Variant>of()
                    : facts.sellable(p).stream().filter(v -> v.colour().equals(wish.colour())).toList();
            // a size that is not sold any more is to be chosen again
            var chosen = kinds.stream().filter(v -> wish.size().isEmpty()
                    ? kinds.size() == 1 && v.size().isEmpty() : v.size().equals(wish.size())).findFirst();
            var size = chosen.map(Product.Variant::size).orElse("");
            var picture = facts.pictures(p, wish.colour()).stream().findFirst().orElse(null);
            if (kinds.isEmpty()) {
                rows.add(new WishRow(p.slug(), p.name(), wish.colour(), size, picture, null, null, null, null,
                        Stand.STOPPED, wish.saved()));
                continue;
            }
            var price = chosen.map(facts::price)
                    .orElseGet(() -> kinds.stream().map(facts::price).min(Comparator.naturalOrder()).orElseThrow());
            int left = chosen.map(facts::left).orElseGet(() -> kinds.stream().mapToInt(facts::left).sum());
            rows.add(new WishRow(p.slug(), p.name(), wish.colour(), size, picture,
                    chosen.map(Product.Variant::id).orElse(null), text(price),
                    price.compareTo(wish.price()) == 0 ? null : text(wish.price()),
                    chosen.isPresent() && left > 0 && left < most ? left : null,
                    left == 0 ? Stand.SOLD_OUT : Stand.OK, wish.saved()));
        }
        return new WishlistPage(list.version(), rows.size(), rows);
    }

    /** Each product in the variant that fits best. If that one has gone in the meantime, another one of the product. */
    private List<Card> cards(List<Hit> hits, Area area) {
        var best = hits.stream().map(Hit::variant).collect(Collectors.toSet());
        var products = catalogue.products(hits.stream().map(Hit::product).toList()).stream()
                .filter(Product::onSale).toList();
        var facts = facts(products);
        var cards = new ArrayList<Card>();
        for (var p : products) {
            facts.sellable(p).stream()
                    .min(Comparator.<Product.Variant, Boolean>comparing(v -> !best.contains(v.id()))
                            .thenComparing(v -> facts.left(v) == 0))
                    .ifPresent(v -> cards.add(card(p, v, facts, area)));
        }
        return cards;
    }

    /**
     * Cards of these products, in this order, each in a kind that can be bought now: a product that is not on sale, or
     * of which nothing is left, is left out.
     */
    List<Card> buyable(List<Long> products, Area area) {
        var live = catalogue.products(products).stream().filter(Product::onSale).toList();
        var facts = facts(live);
        var cards = new ArrayList<Card>();
        for (var p : live) {
            facts.sellable(p).stream().filter(v -> facts.left(v) > 0).findFirst()
                    .ifPresent(v -> cards.add(card(p, v, facts, area)));
        }
        return cards;
    }

    private Card card(Product p, Product.Variant v, Facts facts, Area area) {
        var picture = facts.pictures(p, v.colour()).stream().findFirst().orElse(null);
        var kinds = facts.sellable(p).stream().filter(x -> x.colour().equals(v.colour())).toList();
        boolean soldOut = kinds.stream().allMatch(x -> facts.left(x) == 0);
        var only = kinds.size() == 1 && v.size().isEmpty() ? v.id() : null;
        return new Card(p.slug(), p.name(), v.colour(), picture, money(facts.price(v)),
                arrival(area, p.dispatchDays()), soldOut, !p.videos().isEmpty(), only);
    }

    private Choice choice(Product p, Product.Variant v, Facts facts) {
        var price = facts.price(v);
        int left = facts.left(v);
        var history = prices.past(v.id()).stream().map(h -> new PricePoint(h.from(), text(h.amount()))).toList();
        return new Choice(v.id(), v.colour(), v.size(), money(price), v.mrp() == null ? null : text(v.mrp()),
                unitPrice(p.label(), price), left == 0, left > 0 && left < settings.mostOfOne() ? left : null, history);
    }

    /** The price of one unit. Not said when the pack is one unit, because then it is the same price twice. */
    private static @Nullable String unitPrice(Product.Label label, BigDecimal price) {
        if (label.unitAmount() == null || label.unitName().isEmpty()) {
            return null;
        }
        var unit = price.divide(label.unitAmount(), 2, RoundingMode.HALF_UP);
        return unit.compareTo(price) == 0 ? null : "₹" + unit.toPlainString() + " per " + label.unitName();
    }

    /** The label of the product, in the words the rules use. Empty lines are left out. */
    private static List<LabelLine> label(Product.Label l) {
        var made = switch (l.makerRole()) {
            case "packer" -> "Packed by";
            case "importer" -> "Imported by";
            default -> "Made by";
        };
        var lines = new LinkedHashMap<String, String>();
        lines.put("Country of origin", l.countryOfOrigin());
        lines.put("Common name", l.commonName());
        lines.put("Net quantity", l.netQuantity());
        lines.put(made, joined(l.makerName(), l.makerAddress()));
        lines.put("Consumer care", joined(l.careName(), l.careAddress(), l.carePhone(), l.careEmail()));
        return lines.entrySet().stream().filter(e -> !e.getValue().isEmpty())
                .map(e -> new LabelLine(e.getKey(), e.getValue())).toList();
    }

    private static String joined(String... parts) {
        return String.join(", ", List.of(parts).stream().filter(p -> !p.isEmpty()).toList());
    }

    private Money money(BigDecimal items) {
        var door = prices.atTheDoor(items);
        return new Money(text(door.items()), text(door.delivery()), text(door.door()));
    }

    private Arrival arrival(Area area, int dispatchDays) {
        return arrival(delivery.arrives(area, dispatchDays));
    }

    private static Place place(Area area) {
        return new Place(area.pin(), area.place());
    }

    private static Department department(Category c) {
        return new Department(c.slug(), c.name());
    }

    private static String text(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }

    /** Prices, stock and photos of several products, read together. */
    private Facts facts(List<Product> products) {
        var variants = products.stream().flatMap(p -> p.activeVariants().stream()).map(Product.Variant::id).toList();
        var films = products.stream().flatMap(p -> p.videos().stream()).toList();
        var photos = Stream.concat(products.stream().flatMap(p -> p.photos().stream()).map(Product.Photo::media),
                films.stream().map(Product.Video::poster)).distinct().toList();
        return new Facts(prices.now(variants), stock.left(variants), media.photos(photos),
                media.videos(films.stream().map(Product.Video::media).toList()));
    }

    private record Facts(Map<Long, BigDecimal> prices, Map<Long, Integer> stock, Map<UUID, Photo> photos,
            Map<UUID, Video> videos) {

        /** A variant without a price cannot be sold and is not shown. */
        List<Product.Variant> sellable(Product p) {
            return p.activeVariants().stream().filter(v -> prices.containsKey(v.id())).toList();
        }

        BigDecimal price(Product.Variant v) {
            return Optional.ofNullable(prices.get(v.id())).orElseThrow();
        }

        int left(Product.Variant v) {
            return stock.getOrDefault(v.id(), 0);
        }

        /** The photos of this colour first; without any, the photos that belong to no colour. */
        List<Picture> pictures(Product p, String colour) {
            var own = p.photos().stream().filter(x -> x.colour().equals(colour)).toList();
            Collection<Product.Photo> shown = own.isEmpty() ? p.photos().stream().filter(x -> x.colour().isEmpty()).toList() : own;
            return shown.stream().flatMap(x -> picture(x.media(), x.alt()).stream()).toList();
        }

        List<Clip> clips(Product p) {
            return p.videos().stream().flatMap(v -> clip(v).stream()).toList();
        }

        private Optional<Clip> clip(Product.Video v) {
            return Optional.ofNullable(videos.get(v.media())).flatMap(f -> picture(v.poster(), v.caption())
                    .map(poster -> new Clip(f.id(), v.caption(), (int) Math.round(f.seconds()), f.width(), f.height(),
                            f.widths(), poster)));
        }

        private Optional<Picture> picture(UUID media, String alt) {
            return Optional.ofNullable(photos.get(media))
                    .map(f -> new Picture(f.id(), alt, f.tone(), f.width(), f.height(), f.widths()));
        }
    }
}

package app.shop.backoffice;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.shop.backoffice.Forms.StockList;
import app.shop.backoffice.Forms.StockRow;
import app.shop.catalogue.Catalogue;
import app.shop.catalogue.Product;
import app.shop.catalogue.Product.Variant;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.price.Prices;
import app.shop.settings.Settings;
import app.shop.staff.ActivityLog;
import app.shop.staff.ActivityLog.Change;
import app.shop.stock.Stock;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Prices and stock, one size or colour at a time, because that is how they change in a shop. */
@Service
class StockDesk {

    static final int PAGE = 100;
    private static final String GONE = "This size or colour does not exist any more.";

    private final Catalogue catalogue;
    private final Prices prices;
    private final Stock stock;
    private final Settings settings;
    private final ActivityLog log;

    StockDesk(Catalogue catalogue, Prices prices, Stock stock, Settings settings, ActivityLog log) {
        this.catalogue = catalogue;
        this.prices = prices;
        this.stock = stock;
        this.settings = settings;
        this.log = log;
    }

    /**
     * Every size and colour that is offered, in the order of the shop. Words that are in the name of a product show all of
     * its sizes; words that are only in a SKU show the sizes with that SKU. "few" keeps those that are running low or gone.
     */
    StockList list(Scope scope, String words, boolean few, int page) {
        var needle = words.strip().toLowerCase(Locale.ROOT);
        var found = new ArrayList<Pair>();
        for (var p : catalogue.all(words, null, null, scope.seller())) {
            boolean whole = needle.isEmpty() || p.name().toLowerCase(Locale.ROOT).contains(needle) || p.slug().contains(needle);
            p.activeVariants().stream().filter(v -> whole || v.sku().toLowerCase(Locale.ROOT).contains(needle))
                    .forEach(v -> found.add(new Pair(p, v)));
        }
        var ids = found.stream().map(f -> f.variant().id()).toList();
        var left = stock.left(ids);
        var shown = few ? found.stream().filter(f -> left.getOrDefault(f.variant().id(), 0) < settings.mostOfOne()).toList()
                : found;
        int pages = Math.max(1, (shown.size() + PAGE - 1) / PAGE);
        int at = Math.clamp(page, 1, pages);
        var part = shown.subList((at - 1) * PAGE, Math.min(shown.size(), at * PAGE));
        var price = prices.now(part.stream().map(f -> f.variant().id()).toList());
        return new StockList(part.stream().map(f -> row(f.product(), f.variant(), price, left)).toList(), shown.size(), at,
                pages);
    }

    /** The law does not allow a price above the MRP, the price printed on the product. */
    @Transactional
    StockRow price(Scope scope, long variant, BigDecimal amount) {
        var found = find(scope, variant);
        var v = found.variant();
        if (v.mrp() != null && amount.compareTo(v.mrp()) > 0) {
            throw new Refused("price", "The price can be at most the MRP of " + Phrases.rupees(v.mrp())
                    + ". The law does not allow more.");
        }
        var before = prices.now(List.of(variant)).get(variant);
        if (before == null || before.compareTo(amount) != 0) {
            prices.set(variant, amount);
            log.write("product", found.product().id(), "Changed the price of “" + Phrases.name(found.product(), v) + "”.",
                    List.of(new Change("Price", Phrases.rupees(before), Phrases.rupees(amount))));
        }
        return row(scope, variant);
    }

    @Transactional
    StockRow stock(Scope scope, long variant, int quantity) {
        var found = find(scope, variant);
        int before = stock.left(List.of(variant)).getOrDefault(variant, 0);
        if (before != quantity) {
            stock.set(variant, quantity);
            log.write("product", found.product().id(),
                    "Changed the stock of “" + Phrases.name(found.product(), found.variant()) + "”.",
                    List.of(new Change("Stock", Integer.toString(before), Integer.toString(quantity))));
        }
        return row(scope, variant);
    }

    private StockRow row(Scope scope, long variant) {
        var found = find(scope, variant);
        return row(found.product(), found.variant(), prices.now(List.of(variant)), stock.left(List.of(variant)));
    }

    private StockRow row(Product p, Variant v, Map<Long, BigDecimal> price, Map<Long, Integer> left) {
        int now = left.getOrDefault(v.id(), 0);
        return new StockRow(v.id(), p.id(), p.name(), ProductDesk.code(p.state()), v.sku(), v.colour(), v.size(), v.mrp(),
                price.get(v.id()), now, now < settings.mostOfOne());
    }

    /**
     * Only a size that is offered now: one that was taken away only stays for the orders that have it. A size of
     * somebody else's product is not found either.
     */
    private Pair find(Scope scope, long variant) {
        return catalogue.productsOf(List.of(variant)).stream().findFirst().flatMap(catalogue::product).filter(scope::has)
                .flatMap(p -> p.activeVariants().stream().filter(v -> v.id() == variant).findFirst().map(v -> new Pair(p, v)))
                .orElseThrow(() -> new NotFound(GONE));
    }

    private record Pair(Product product, Variant variant) {}
}

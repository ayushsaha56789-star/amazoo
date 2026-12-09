package app.shop.storefront;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import app.shop.cart.Carts;
import app.shop.catalogue.Catalogue;
import app.shop.catalogue.Category;
import app.shop.catalogue.Product;
import app.shop.delivery.Delivery;
import app.shop.picks.GoesWith;
import app.shop.picks.Together;
import app.shop.platform.NotFound;
import app.shop.storefront.Views.PickReason;
import app.shop.storefront.Views.PickRow;
import app.shop.storefront.Views.Picks;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Other things to look at, next to a product or the cart: first what the shop's team chose to go well with it, then
 * what shoppers often bought with it, then more of its department. Never what is already on the page or in the cart,
 * nor one thing twice, and only what can be bought now. Nothing is kept for them, and what somebody looks at is not
 * followed: they come from the team's choice and the orders alone, see {@link GoesWith} and {@link Together}.
 */
@Service
class Picking {

    /** At most so many things in a row. */
    static final int ROW = 8;

    private final Catalogue catalogue;
    private final Carts carts;
    private final Delivery delivery;
    private final Together together;
    private final GoesWith goesWith;
    private final Storefront storefront;

    Picking(Catalogue catalogue, Carts carts, Delivery delivery, Together together, GoesWith goesWith,
            Storefront storefront) {
        this.catalogue = catalogue;
        this.carts = carts;
        this.delivery = delivery;
        this.together = together;
        this.goesWith = goesWith;
        this.storefront = storefront;
    }

    /** Next to a product on sale. */
    Picks product(String slug, @Nullable String pin) {
        var p = catalogue.live(slug).orElseThrow(() -> new NotFound("This product is not in the shop any more."));
        return picks(Set.of(p.id()), goesWith.of(p.id()), p.category(), "Goes well with this", "Often bought with this",
                pin);
    }

    /**
     * Next to the cart of a browser: none while it is empty. The department is the one of the newest thing in it, which
     * the cart has first.
     */
    Picks cart(@Nullable UUID owner, @Nullable String pin) {
        var lines = owner == null ? List.<Carts.Line>of() : carts.of(owner).lines();
        if (lines.isEmpty()) {
            return new Picks(List.of());
        }
        var inCart = Set.copyOf(catalogue.productsOf(lines.stream().map(Carts.Line::variant).toList()));
        var newest = catalogue.productsOf(List.of(lines.getFirst().variant()));
        var department = catalogue.products(List.copyOf(newest)).stream().map(Product::category).findFirst().orElse(null);
        // what goes with the newest thing in the cart first, then with the one before it, and so on
        var inOrder = new ArrayList<Long>();
        lines.stream().flatMap(l -> catalogue.productsOf(List.of(l.variant())).stream()).distinct().forEach(inOrder::add);
        var chosen = goesWith.of(inOrder);
        var withThem = inOrder.stream().flatMap(p -> chosen.getOrDefault(p, List.of()).stream()).distinct().toList();
        return picks(inCart, withThem, department, "Goes well with what is in your cart",
                "Often bought with what is in your cart", pin);
    }

    private Picks picks(Set<Long> shown, List<Long> chosen, @Nullable Category department, String chosenTitle,
            String boughtTitle, @Nullable String pin) {
        var area = delivery.areaOrHome(pin);
        var rows = new ArrayList<PickRow>();
        var taken = new HashSet<String>();
        var goes = storefront.buyable(chosen.stream().filter(p -> !shown.contains(p)).toList(), area).stream()
                .limit(ROW).toList();
        if (!goes.isEmpty()) {
            rows.add(new PickRow(PickReason.CHOSEN, chosenTitle, goes));
            goes.forEach(c -> taken.add(c.slug()));
        }
        var bought = storefront.buyable(together.boughtWith(shown).stream().map(Together.Pair::product).toList(), area)
                .stream().filter(c -> !taken.contains(c.slug())).limit(ROW).toList();
        if (!bought.isEmpty()) {
            rows.add(new PickRow(PickReason.TOGETHER, boughtTitle, bought));
            bought.forEach(c -> taken.add(c.slug()));
        }
        if (department != null) {
            var more = catalogue.live(department.slug(), 0, ROW + shown.size() + taken.size()).stream()
                    .filter(p -> !shown.contains(p.id()) && !taken.contains(p.slug())).map(Product::id).toList();
            var cards = storefront.buyable(more, area).stream().limit(ROW).toList();
            if (!cards.isEmpty()) {
                rows.add(new PickRow(PickReason.DEPARTMENT, "More in " + department.name(), cards));
            }
        }
        return new Picks(rows);
    }
}

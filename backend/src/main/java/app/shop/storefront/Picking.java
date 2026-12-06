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
import app.shop.picks.Together;
import app.shop.platform.NotFound;
import app.shop.storefront.Views.PickReason;
import app.shop.storefront.Views.PickRow;
import app.shop.storefront.Views.Picks;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Other things to look at, next to a product or the cart: first what shoppers often bought with it, then more of its
 * department. Never what is already on the page or in the cart, and only what can be bought now. Nothing is kept for
 * them, and what somebody looks at is not followed: they come from the orders alone, see {@link Together}.
 */
@Service
class Picking {

    /** At most so many things in a row. */
    static final int ROW = 8;

    private final Catalogue catalogue;
    private final Carts carts;
    private final Delivery delivery;
    private final Together together;
    private final Storefront storefront;

    Picking(Catalogue catalogue, Carts carts, Delivery delivery, Together together, Storefront storefront) {
        this.catalogue = catalogue;
        this.carts = carts;
        this.delivery = delivery;
        this.together = together;
        this.storefront = storefront;
    }

    /** Next to a product on sale. */
    Picks product(String slug, @Nullable String pin) {
        var p = catalogue.live(slug).orElseThrow(() -> new NotFound("This product is not in the shop any more."));
        return picks(Set.of(p.id()), p.category(), "Often bought with this", pin);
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
        var department = catalogue.products(List.copyOf(catalogue.productsOf(List.of(lines.getFirst().variant()))))
                .stream().map(Product::category).findFirst().orElse(null);
        return picks(inCart, department, "Often bought with what is in your cart", pin);
    }

    private Picks picks(Set<Long> shown, @Nullable Category department, String title, @Nullable String pin) {
        var area = delivery.areaOrHome(pin);
        var rows = new ArrayList<PickRow>();
        var bought = storefront.buyable(together.boughtWith(shown).stream().map(Together.Pair::product).toList(), area)
                .stream().limit(ROW).toList();
        if (!bought.isEmpty()) {
            rows.add(new PickRow(PickReason.TOGETHER, title, bought));
        }
        if (department != null) {
            var taken = new HashSet<String>();
            bought.forEach(c -> taken.add(c.slug()));
            var more = catalogue.live(department.slug(), 0, ROW + shown.size() + bought.size()).stream()
                    .filter(p -> !shown.contains(p.id()) && !taken.contains(p.slug())).map(Product::id).toList();
            var cards = storefront.buyable(more, area).stream().limit(ROW).toList();
            if (!cards.isEmpty()) {
                rows.add(new PickRow(PickReason.DEPARTMENT, "More in " + department.name(), cards));
            }
        }
        return new Picks(rows);
    }
}

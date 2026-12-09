package app.shop.backoffice;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;

import app.shop.backoffice.Forms.GoesWithList;
import app.shop.backoffice.Forms.GoesWithRow;
import app.shop.catalogue.Catalogue;
import app.shop.catalogue.Product;
import app.shop.media.MediaStore;
import app.shop.picks.GoesWith;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.staff.ActivityLog;
import app.shop.staff.ActivityLog.Change;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Goes well with this: the other products the team chose to show first on the page of a product, in their order. Who
 * may change products may change them, and every change is in the log.
 */
@Service
class GoesWithDesk {

    private static final String GONE = "This product does not exist any more.";

    private final Catalogue catalogue;
    private final GoesWith goesWith;
    private final MediaStore media;
    private final ActivityLog log;

    GoesWithDesk(Catalogue catalogue, GoesWith goesWith, MediaStore media, ActivityLog log) {
        this.catalogue = catalogue;
        this.goesWith = goesWith;
        this.media = media;
        this.log = log;
    }

    GoesWithList of(long id) {
        product(id);
        return list(catalogue.products(goesWith.of(id)));
    }

    /** The whole new list in its order: to add one, to move one or to take one away. */
    @Transactional
    GoesWithList choose(long id, List<Long> others) {
        var p = product(id);
        if (others.size() > GoesWith.MOST) {
            throw new Refused("ids", "At most " + GoesWith.MOST + " products can go with one product.");
        }
        if (others.contains(id)) {
            throw new Refused("ids", "A product cannot go with itself.");
        }
        if (new HashSet<>(others).size() < others.size()) {
            throw new Refused("ids", "Each product can be in the list once.");
        }
        var chosen = catalogue.products(others);
        if (chosen.size() < others.size()) {
            throw new Refused("ids", "One of these products does not exist any more. Please load the page again.");
        }
        var before = catalogue.products(goesWith.of(id));
        if (!before.stream().map(Product::id).toList().equals(others)) {
            goesWith.choose(id, others);
            log.write("product", id, "Changed what goes well with “" + p.name() + "”.",
                    List.of(new Change("Goes well with this", names(before), names(chosen))));
        }
        return list(chosen);
    }

    private GoesWithList list(List<Product> products) {
        var photos = media.photos(products.stream().flatMap(p -> p.photos().stream().limit(1))
                .map(Product.Photo::media).toList());
        var rows = products.stream().map(p -> new GoesWithRow(p.id(), p.name(), p.category().name(),
                ProductDesk.code(p.state()), p.photos().stream().findFirst()
                        .flatMap(f -> Optional.ofNullable(photos.get(f.media())).map(m -> ProductDesk.image(m, f.alt())))
                        .orElse(null)))
                .toList();
        return new GoesWithList(rows, GoesWith.MOST);
    }

    private static String names(List<Product> products) {
        return products.isEmpty() ? "None" : String.join(", ", products.stream().map(Product::name).toList());
    }

    private Product product(long id) {
        return catalogue.product(id).orElseThrow(() -> new NotFound(GONE));
    }
}

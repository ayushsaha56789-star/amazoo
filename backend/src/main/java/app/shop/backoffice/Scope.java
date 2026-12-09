package app.shop.backoffice;

import app.shop.catalogue.Product;

import org.jspecify.annotations.Nullable;

/**
 * Whose products somebody looks after: every product, for the shop's own staff, or those of one row of seller, for a
 * seller on its own pages. A product of somebody else is not found, as if it were not there.
 */
record Scope(@Nullable Long seller) {

    /** The shop's own staff: every product, of the shop and of every seller. */
    static final Scope ALL = new Scope(null);

    boolean has(Product p) {
        return seller == null || p.seller() == seller;
    }
}

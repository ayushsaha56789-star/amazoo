package app.shop.storefront;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import app.shop.search.Ask;
import app.shop.search.Search;
import app.shop.storefront.Views.Help;
import app.shop.storefront.Views.Place;
import app.shop.storefront.Views.ProductPage;
import app.shop.storefront.Views.Reels;
import app.shop.storefront.Views.ShopInfo;
import app.shop.storefront.Views.Wall;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** What a shopper's browser may ask. "pin" is the PIN code the shopper has chosen, if any. */
@RestController
@RequestMapping("/api/shop")
class StorefrontController {

    private static final int LAST_PAGE = 200;

    private final Storefront storefront;
    private final Search search;

    record Missed(@Nullable String q) {}

    StorefrontController(Storefront storefront, Search search) {
        this.storefront = storefront;
        this.search = search;
    }

    @GetMapping
    ShopInfo shop(@RequestParam(required = false) @Nullable String pin) {
        return storefront.shop(pin);
    }

    /** Who runs the shop, and how to reach a person. */
    @GetMapping("/help")
    Help help() {
        return storefront.help();
    }

    /**
     * The wall of products. "q" is what somebody typed or said, "with" are the filters they picked, "without" the chips
     * they took away, and "exact" means that the spelling is not to be repaired.
     */
    @GetMapping("/products")
    Wall products(@RequestParam(required = false) @Nullable String department, @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "") List<String> with, @RequestParam(defaultValue = "") List<String> without,
            @RequestParam(defaultValue = "false") boolean exact, @RequestParam(defaultValue = "match") String sort,
            @RequestParam(defaultValue = "0") int page, @RequestParam(required = false) @Nullable String pin) {
        int from = Math.clamp(page, 0, LAST_PAGE) * Storefront.WALL;
        return storefront.wall(new Ask(q, department, with, Set.copyOf(without), exact, order(sort), from, Storefront.WALL), pin);
    }

    /** A search that did not find what it asked for. Only the words are kept, and nothing about the person. */
    @PostMapping("/missed")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void missed(@RequestBody Missed missed) {
        Optional.ofNullable(missed.q()).ifPresent(search::missed);
    }

    @GetMapping("/products/{slug}")
    ProductPage product(@PathVariable String slug, @RequestParam(required = false) @Nullable String pin) {
        return storefront.product(slug, pin);
    }

    /** One video of every product that has one. "start" is the product somebody wants to see first, the others follow. */
    @GetMapping("/videos")
    Reels videos(@RequestParam(required = false) @Nullable String start, @RequestParam(defaultValue = "0") int page,
            @RequestParam(required = false) @Nullable String pin) {
        return storefront.videos(start, Math.clamp(page, 0, LAST_PAGE) * Storefront.REELS, pin);
    }

    @GetMapping("/places/{pin}")
    Place place(@PathVariable String pin) {
        return storefront.place(pin);
    }

    private static Ask.Order order(String sort) {
        return Arrays.stream(Ask.Order.values()).filter(o -> o.name().equalsIgnoreCase(sort)).findFirst().orElse(Ask.Order.MATCH);
    }
}

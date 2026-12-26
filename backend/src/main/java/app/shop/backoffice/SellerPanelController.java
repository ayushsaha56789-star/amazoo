package app.shop.backoffice;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

import app.shop.backoffice.Forms.DepartmentRow;
import app.shop.backoffice.Forms.ModelText;
import app.shop.backoffice.Forms.PhotoText;
import app.shop.backoffice.Forms.PriceText;
import app.shop.backoffice.Forms.ProductForm;
import app.shop.backoffice.Forms.ProductList;
import app.shop.backoffice.Forms.ProductText;
import app.shop.backoffice.Forms.Sequence;
import app.shop.backoffice.Forms.StateText;
import app.shop.backoffice.Forms.StockList;
import app.shop.backoffice.Forms.StockRow;
import app.shop.backoffice.Forms.StockText;
import app.shop.backoffice.Forms.Variants;
import app.shop.backoffice.Forms.VideoText;
import app.shop.media.MediaStore;
import app.shop.orders.Orders;
import app.shop.platform.NotFound;
import app.shop.sellers.Sellers;
import app.shop.sellers.Sellers.SellerStatus;
import app.shop.staff.Person;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;

import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * A seller's own products, with their sizes, photos, videos, 3D models, prices and stock, on the admin website. The
 * same work as the shop's own staff do, with the same checks, but only on the seller's own products: any other product
 * is "not found", so its number tells nothing. A seller picks from the shop's departments and never adds one; what goes
 * well with a product, the search words, coupons and the shop's settings stay the shop's work. A seller sees the orders
 * that hold their things, with those things only, and nothing of who placed them.
 */
@RestController
@RequestMapping("/api/seller")
class SellerPanelController {

    static final String NO_SELLER = "This account sells nothing on the shop now.";
    static final int ORDERS_PAGE = 50;

    /** One of the seller's things in an order: how many, and what they cost then. */
    record SellerOrderLine(String sku, String name, String colour, String size, int quantity, String each,
            String sum) {}

    /**
     * An order that holds things of the seller: its number, how far it is, when it was confirmed, the day the shopper
     * was promised, and the seller's things in it with what they come to. Nothing of who placed it.
     */
    record SellerOrderRow(String number, Orders.Status status, Instant confirmedAt, LocalDate arrivesOn,
            List<SellerOrderLine> lines, String sum) {}

    record SellerOrderList(List<SellerOrderRow> rows, int total, int page, int pages) {}

    private final ProductDesk products;
    private final StockDesk stock;
    private final DepartmentDesk departments;
    private final MediaStore media;
    private final Sellers sellers;
    private final Orders orders;

    SellerPanelController(ProductDesk products, StockDesk stock, DepartmentDesk departments, MediaStore media,
            Sellers sellers, Orders orders) {
        this.products = products;
        this.stock = stock;
        this.departments = departments;
        this.media = media;
        this.sellers = sellers;
        this.orders = orders;
    }

    /** The seller of the account, when it is approved and not stopped. */
    private Scope scope(Person person) {
        return sellers.ofAccount(person.id())
                .filter(s -> s.status() == SellerStatus.APPROVED && s.sellerId() != null && s.stoppedAt() == null)
                .map(s -> new Scope(s.sellerId())).orElseThrow(() -> new NotFound(NO_SELLER));
    }

    @Operation(operationId = "sellerProducts")
    @GetMapping("/products")
    ProductList list(@AuthenticationPrincipal Person person, @RequestParam(defaultValue = "") String q,
            @RequestParam(required = false) @Nullable String state,
            @RequestParam(required = false) @Nullable Long department, @RequestParam(defaultValue = "false") boolean few,
            @RequestParam(defaultValue = "1") int page) {
        return products.list(scope(person), q, state, department, null, few, page);
    }

    @Operation(operationId = "sellerNewProduct")
    @GetMapping("/products/new")
    ProductText fresh(@AuthenticationPrincipal Person person) {
        return products.fresh(scope(person));
    }

    /** A new product is a draft of the seller's own. */
    @Operation(operationId = "sellerCreateProduct")
    @PostMapping("/products")
    ProductForm create(@AuthenticationPrincipal Person person, @Valid @RequestBody ProductText text) {
        return products.create(scope(person), text);
    }

    @Operation(operationId = "sellerProduct")
    @GetMapping("/products/{id}")
    ProductForm form(@AuthenticationPrincipal Person person, @PathVariable long id) {
        return products.form(scope(person), id);
    }

    @Operation(operationId = "sellerChangeProduct")
    @PutMapping("/products/{id}")
    ProductForm change(@AuthenticationPrincipal Person person, @PathVariable long id,
            @Valid @RequestBody ProductText text) {
        return products.change(scope(person), id, text);
    }

    @Operation(operationId = "sellerProductVariants")
    @PutMapping("/products/{id}/variants")
    ProductForm variants(@AuthenticationPrincipal Person person, @PathVariable long id,
            @Valid @RequestBody Variants variants) {
        return products.variants(scope(person), id, variants.variants());
    }

    @Operation(operationId = "sellerProductState")
    @PutMapping("/products/{id}/state")
    ProductForm state(@AuthenticationPrincipal Person person, @PathVariable long id,
            @Valid @RequestBody StateText state) {
        return products.state(scope(person), id, state.state());
    }

    @Operation(operationId = "sellerAddPhoto")
    @PostMapping(path = "/products/{id}/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ProductForm addPhoto(@AuthenticationPrincipal Person person, @PathVariable long id,
            @RequestParam("file") MultipartFile file, @RequestParam(defaultValue = "") String colour,
            @RequestParam(defaultValue = "") String alt) throws IOException {
        var scope = scope(person);
        products.exists(scope, id);
        return products.addPhoto(scope, id, media.addPhoto(ProductController.photo(file)), colour, alt);
    }

    @Operation(operationId = "sellerChangePhoto")
    @PutMapping("/products/{id}/photos/{photo}")
    ProductForm changePhoto(@AuthenticationPrincipal Person person, @PathVariable long id, @PathVariable long photo,
            @Valid @RequestBody PhotoText text) {
        return products.changePhoto(scope(person), id, photo, text);
    }

    @Operation(operationId = "sellerRemovePhoto")
    @DeleteMapping("/products/{id}/photos/{photo}")
    ProductForm removePhoto(@AuthenticationPrincipal Person person, @PathVariable long id, @PathVariable long photo) {
        return products.removePhoto(scope(person), id, photo);
    }

    @Operation(operationId = "sellerOrderPhotos")
    @PutMapping("/products/{id}/photos")
    ProductForm orderPhotos(@AuthenticationPrincipal Person person, @PathVariable long id,
            @Valid @RequestBody Sequence order) {
        return products.orderPhotos(scope(person), id, order.ids());
    }

    @Operation(operationId = "sellerAddVideo")
    @PostMapping(path = "/products/{id}/videos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ProductForm addVideo(@AuthenticationPrincipal Person person, @PathVariable long id,
            @RequestParam("file") MultipartFile file, @RequestParam(defaultValue = "") String caption)
            throws IOException {
        var scope = scope(person);
        products.exists(scope, id);
        var made = ProductController.video(media, file);
        return products.addVideo(scope, id, made.video().id(), made.poster().id(), caption);
    }

    @Operation(operationId = "sellerChangeVideo")
    @PutMapping("/products/{id}/videos/{video}")
    ProductForm changeVideo(@AuthenticationPrincipal Person person, @PathVariable long id, @PathVariable long video,
            @Valid @RequestBody VideoText text) {
        return products.changeVideo(scope(person), id, video, text.caption());
    }

    @Operation(operationId = "sellerRemoveVideo")
    @DeleteMapping("/products/{id}/videos/{video}")
    ProductForm removeVideo(@AuthenticationPrincipal Person person, @PathVariable long id, @PathVariable long video) {
        return products.removeVideo(scope(person), id, video);
    }

    @Operation(operationId = "sellerOrderVideos")
    @PutMapping("/products/{id}/videos")
    ProductForm orderVideos(@AuthenticationPrincipal Person person, @PathVariable long id,
            @Valid @RequestBody Sequence order) {
        return products.orderVideos(scope(person), id, order.ids());
    }

    @Operation(operationId = "sellerSetModel")
    @PostMapping(path = "/products/{id}/model", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ProductForm setModel(@AuthenticationPrincipal Person person, @PathVariable long id,
            @RequestParam("file") MultipartFile file, @RequestParam(defaultValue = "") String alt) throws IOException {
        var scope = scope(person);
        products.exists(scope, id);
        return products.setModel(scope, id, ProductController.model(media, file, alt).id(), alt);
    }

    @Operation(operationId = "sellerChangeModel")
    @PutMapping("/products/{id}/model")
    ProductForm changeModel(@AuthenticationPrincipal Person person, @PathVariable long id,
            @Valid @RequestBody ModelText text) {
        return products.changeModel(scope(person), id, text.alt());
    }

    @Operation(operationId = "sellerRemoveModel")
    @DeleteMapping("/products/{id}/model")
    ProductForm removeModel(@AuthenticationPrincipal Person person, @PathVariable long id) {
        return products.removeModel(scope(person), id);
    }

    /** The shop's departments, with how many of the seller's own products are in each. */
    @Operation(operationId = "sellerDepartments")
    @GetMapping("/departments")
    List<DepartmentRow> departments(@AuthenticationPrincipal Person person) {
        return departments.list(scope(person));
    }

    @Operation(operationId = "sellerStock")
    @GetMapping("/stock")
    StockList stock(@AuthenticationPrincipal Person person, @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "false") boolean few, @RequestParam(defaultValue = "1") int page) {
        return stock.list(scope(person), q, few, page);
    }

    @Operation(operationId = "sellerChangeStock")
    @PutMapping("/stock/{variant}")
    StockRow changeStock(@AuthenticationPrincipal Person person, @PathVariable long variant,
            @Valid @RequestBody StockText text) {
        return stock.stock(scope(person), variant, text.left());
    }

    @Operation(operationId = "sellerChangePrice")
    @PutMapping("/prices/{variant}")
    StockRow changePrice(@AuthenticationPrincipal Person person, @PathVariable long variant,
            @Valid @RequestBody PriceText text) {
        return stock.price(scope(person), variant, text.price());
    }

    /** The orders that hold the seller's things, newest first, with those things only. */
    @Operation(operationId = "sellerOrders")
    @GetMapping("/orders")
    SellerOrderList orders(@AuthenticationPrincipal Person person, @RequestParam(defaultValue = "1") int page) {
        var scope = scope(person);
        int at = Math.max(1, page);
        var found = orders.ofSeller(Objects.requireNonNull(scope.seller()), (at - 1) * ORDERS_PAGE, ORDERS_PAGE);
        var rows = found.orders().stream().map(o -> {
            var lines = o.lines().stream().map(l -> new SellerOrderLine(l.sku(), l.name(), l.colour(), l.size(),
                    l.quantity(), Phrases.rupees(l.price()), Phrases.rupees(sum(l)))).toList();
            var sum = o.lines().stream().map(SellerPanelController::sum).reduce(BigDecimal.ZERO, BigDecimal::add);
            return new SellerOrderRow(o.shown(), o.status(), o.confirmedAt(), o.arrivesOn(), lines,
                    Phrases.rupees(sum));
        }).toList();
        int pages = Math.max(1, (found.total() + ORDERS_PAGE - 1) / ORDERS_PAGE);
        return new SellerOrderList(rows, found.total(), at, pages);
    }

    private static BigDecimal sum(Orders.SellerLine line) {
        return line.price().multiply(BigDecimal.valueOf(line.quantity()));
    }
}

package app.shop.backoffice;

import java.io.IOException;

import app.shop.backoffice.Forms.ModelText;
import app.shop.backoffice.Forms.PhotoText;
import app.shop.backoffice.Forms.ProductForm;
import app.shop.backoffice.Forms.ProductList;
import app.shop.backoffice.Forms.ProductText;
import app.shop.backoffice.Forms.Sequence;
import app.shop.backoffice.Forms.StateText;
import app.shop.backoffice.Forms.Variants;
import app.shop.backoffice.Forms.VideoText;
import app.shop.media.MediaStore;
import app.shop.media.Model;
import app.shop.media.Video;
import app.shop.platform.Refused;

import jakarta.validation.Valid;

import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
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
 * Products for the people who look after them. Every change answers with the whole product as it is now, so the page
 * never shows something old.
 */
@RestController
@RequestMapping("/api/admin/products")
class ProductController {

    /** A photo larger than this is not a product photo, and it would take too much memory to read. */
    private static final long LARGEST_PHOTO = 30L * 1024 * 1024;

    private final ProductDesk desk;
    private final MediaStore media;

    ProductController(ProductDesk desk, MediaStore media) {
        this.desk = desk;
        this.media = media;
    }

    /**
     * "q" looks in names, web addresses and SKUs. "few" keeps the products of which a size is running low or gone.
     * "seller" keeps those of one row of seller: the shop's own, or another seller's.
     */
    @GetMapping
    ProductList list(@RequestParam(defaultValue = "") String q, @RequestParam(required = false) @Nullable String state,
            @RequestParam(required = false) @Nullable Long department,
            @RequestParam(required = false) @Nullable Long seller, @RequestParam(defaultValue = "false") boolean few,
            @RequestParam(defaultValue = "1") int page) {
        return desk.list(Scope.ALL, q, state, department, seller, few, page);
    }

    /** What the form of a new product starts with. */
    @GetMapping("/new")
    ProductText fresh() {
        return desk.fresh(Scope.ALL);
    }

    /** A new product is a draft: it goes on sale only when it has everything it needs. */
    @PostMapping
    ProductForm create(@Valid @RequestBody ProductText text) {
        return desk.create(Scope.ALL, text);
    }

    @GetMapping("/{id}")
    ProductForm form(@PathVariable long id) {
        return desk.form(Scope.ALL, id);
    }

    @PutMapping("/{id}")
    ProductForm change(@PathVariable long id, @Valid @RequestBody ProductText text) {
        return desk.change(Scope.ALL, id, text);
    }

    /** All sizes and colours of the product, in their order. Those that are not in the list are no longer offered. */
    @PutMapping("/{id}/variants")
    ProductForm variants(@PathVariable long id, @Valid @RequestBody Variants variants) {
        return desk.variants(Scope.ALL, id, variants.variants());
    }

    @PutMapping("/{id}/state")
    ProductForm state(@PathVariable long id, @Valid @RequestBody StateText state) {
        return desk.state(Scope.ALL, id, state.state());
    }

    /** "colour" is one of the colours of the product, or empty when the photo shows all of them. */
    @PostMapping(path = "/{id}/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ProductForm addPhoto(@PathVariable long id, @RequestParam("file") MultipartFile file,
            @RequestParam(defaultValue = "") String colour, @RequestParam(defaultValue = "") String alt) throws IOException {
        desk.exists(Scope.ALL, id);
        return desk.addPhoto(Scope.ALL, id, media.addPhoto(photo(file)), colour, alt);
    }

    @PutMapping("/{id}/photos/{photo}")
    ProductForm changePhoto(@PathVariable long id, @PathVariable long photo, @Valid @RequestBody PhotoText text) {
        return desk.changePhoto(Scope.ALL, id, photo, text);
    }

    @DeleteMapping("/{id}/photos/{photo}")
    ProductForm removePhoto(@PathVariable long id, @PathVariable long photo) {
        return desk.removePhoto(Scope.ALL, id, photo);
    }

    /** The ids of all photos of the product, in their new order. */
    @PutMapping("/{id}/photos")
    ProductForm orderPhotos(@PathVariable long id, @Valid @RequestBody Sequence order) {
        return desk.orderPhotos(Scope.ALL, id, order.ids());
    }

    /** Preparing a video takes some seconds. It happens before the product is touched, so nothing waits for it. */
    @PostMapping(path = "/{id}/videos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ProductForm addVideo(@PathVariable long id, @RequestParam("file") MultipartFile file,
            @RequestParam(defaultValue = "") String caption) throws IOException {
        desk.exists(Scope.ALL, id);
        var made = video(media, file);
        return desk.addVideo(Scope.ALL, id, made.video().id(), made.poster().id(), caption);
    }

    @PutMapping("/{id}/videos/{video}")
    ProductForm changeVideo(@PathVariable long id, @PathVariable long video, @Valid @RequestBody VideoText text) {
        return desk.changeVideo(Scope.ALL, id, video, text.caption());
    }

    @DeleteMapping("/{id}/videos/{video}")
    ProductForm removeVideo(@PathVariable long id, @PathVariable long video) {
        return desk.removeVideo(Scope.ALL, id, video);
    }

    /** The ids of all videos of the product, in their new order. */
    @PutMapping("/{id}/videos")
    ProductForm orderVideos(@PathVariable long id, @Valid @RequestBody Sequence order) {
        return desk.orderVideos(Scope.ALL, id, order.ids());
    }

    /** A 3D model (.glb) of at most 25 MB, in place of the one the product had. "alt" says what it shows. */
    @PostMapping(path = "/{id}/model", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ProductForm setModel(@PathVariable long id, @RequestParam("file") MultipartFile file,
            @RequestParam(defaultValue = "") String alt) throws IOException {
        desk.exists(Scope.ALL, id);
        return desk.setModel(Scope.ALL, id, model(media, file, alt).id(), alt);
    }

    @PutMapping("/{id}/model")
    ProductForm changeModel(@PathVariable long id, @Valid @RequestBody ModelText text) {
        return desk.changeModel(Scope.ALL, id, text.alt());
    }

    @DeleteMapping("/{id}/model")
    ProductForm removeModel(@PathVariable long id) {
        return desk.removeModel(Scope.ALL, id);
    }

    /** The bytes of a photo that was sent, after making sure it is one. */
    static byte[] photo(MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            throw new Refused("file", "Please choose a photo.");
        }
        if (file.getSize() > LARGEST_PHOTO) {
            throw new Refused("file", "This photo is too large: at most 30 MB.");
        }
        return file.getBytes();
    }

    /** A video that was sent, prepared to be shown, with its poster. */
    static Video.New video(MediaStore media, MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            throw new Refused("file", "Please choose a video.");
        }
        try (var in = file.getInputStream()) {
            return media.addVideo(in);
        }
    }

    /**
     * A 3D model that was sent, after making sure it is one the shop can show. Its words are checked first, so that a
     * model is never kept for nothing.
     */
    static Model model(MediaStore media, MultipartFile file, String alt) throws IOException {
        if (alt.strip().length() > ProductDesk.LONGEST_ALT) {
            throw new Refused("alt", "At most 200 letters.");
        }
        if (file.isEmpty()) {
            throw new Refused("file", "Please choose a 3D model: a .glb file.");
        }
        try (var in = file.getInputStream()) {
            return media.addModel(in);
        }
    }
}

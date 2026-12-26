package app.shop.local;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import app.shop.catalogue.Catalogue;
import app.shop.catalogue.CatalogueEditor;
import app.shop.catalogue.Product;
import app.shop.catalogue.Product.Label;
import app.shop.catalogue.Product.State;
import app.shop.catalogue.Product.Tag;
import app.shop.catalogue.Product.Tax;
import app.shop.delivery.Delivery;
import app.shop.media.MediaStore;
import app.shop.picks.GoesWith;
import app.shop.price.Prices;
import app.shop.stock.Stock;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Brings the invented products of the design into the shop, through the same doors the admin pages use. */
@Component
@Profile({"local", "samples"})
@ConditionalOnProperty("shop.local.samples")
class SampleShop implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SampleShop.class);

    private final JsonMapper json;
    private final Catalogue catalogue;
    private final CatalogueEditor editor;
    private final Prices prices;
    private final Stock stock;
    private final MediaStore media;
    private final Delivery delivery;
    private final GoesWith goesWith;
    private final Clock clock;

    record Samples(List<Area> areas, List<String> departments, Label label, List<Sample> products) {}

    record Area(String prefix, String place, int extraDays) {}

    record Sample(String name, String department, String commonName, String netQuantity, String summary, List<String> facts,
            int dispatchDays, BigDecimal mrp, List<Past> prices, List<Colour> colours, List<String> sizes,
            List<String> soldOutSizes, List<Tag> tags, @Nullable Film video, @Nullable Model model, @Nullable Tax tax,
            @Nullable List<String> goesWith) {}

    /** "was": how the earlier sample film was written. */
    record Film(String file, String caption, @Nullable Was was) {}

    /** A 3D model of the product (.glb), and what it shows. */
    record Model(String file, String alt) {}

    record Past(int daysAgo, BigDecimal price) {}

    /** The first photo of a colour, and maybe more of it, like close-ups. "was": how the earlier first photo was written. */
    record Colour(String name, String hex, int left, String photo, String alt, @Nullable List<Shot> more,
            @Nullable Was was) {}

    record Shot(String photo, String alt) {}

    /**
     * How an earlier sample photo or film was written: its alt or caption, and the tone of its picture. One that a shop
     * still shows just so was not changed by anybody, and it is changed for the new one, once: the new one has other
     * words.
     */
    record Was(String text, String tone) {}

    SampleShop(JsonMapper json, Catalogue catalogue, CatalogueEditor editor, Prices prices, Stock stock, MediaStore media,
            Delivery delivery, GoesWith goesWith, Clock clock) {
        this.json = json;
        this.catalogue = catalogue;
        this.editor = editor;
        this.prices = prices;
        this.stock = stock;
        this.media = media;
        this.delivery = delivery;
        this.goesWith = goesWith;
        this.clock = clock;
    }

    /** A shop that is empty is filled. Samples that came later are added to the sample products, and nothing else is touched. */
    @Override
    @Transactional
    public void run(ApplicationArguments args) throws IOException {
        var samples = json.readValue(text("products.json"), Samples.class);
        if (catalogue.empty()) {
            log.info("The shop is empty, filling it with sample products");
            samples.areas.forEach(a -> delivery.deliverTo(a.prefix, a.place, a.extraDays));
            var departments = new HashMap<String, Long>();
            samples.departments.forEach(d -> departments.put(d, editor.addCategory(d)));
            for (var s : samples.products) {
                create(s, departments.get(s.department), samples.label);
            }
            log.info("{} sample products are in the shop", samples.products.size());
        }
        for (var p : catalogue.live(null, 0, Integer.MAX_VALUE)) {
            for (var s : samples.products) {
                if (p.name().equals(s.name) && p.label().makerName().equals(samples.label.makerName())) {
                    addTax(p.id(), s);
                    addColours(p, s);
                    renewPhotos(p.id(), s);
                    addPhotos(p.id(), s);
                    renewVideo(p.id(), s);
                    var now = catalogue.product(p.id()).orElseThrow();
                    addVideo(now, s);
                    addModel(now, s);
                }
            }
        }
        if (goesWith.none()) {
            chooseGoesWith(samples);
        }
    }

    /**
     * While no product has anything that goes well with it, each sample product gets the samples the file names for it,
     * as the team would choose them in the admin. A list somebody made in the admin is never touched.
     */
    private void chooseGoesWith(Samples samples) {
        var ids = new HashMap<String, Long>();
        for (var p : catalogue.live(null, 0, Integer.MAX_VALUE)) {
            if (p.label().makerName().equals(samples.label.makerName())) {
                ids.put(p.name(), p.id());
            }
        }
        int chosen = 0;
        for (var s : samples.products) {
            var id = ids.get(s.name);
            if (id == null || s.goesWith == null) {
                continue;
            }
            var others = s.goesWith.stream().map(ids::get).filter(o -> o != null && !o.equals(id)).distinct()
                    .limit(GoesWith.MOST).toList();
            if (!others.isEmpty()) {
                goesWith.choose(id, others);
                chosen++;
            }
        }
        log.info("{} sample products have what goes well with them", chosen);
    }

    private void create(Sample s, long department, Label l) throws IOException {
        var label = new Label(l.countryOfOrigin(), s.commonName, s.netQuantity, l.makerRole(), l.makerName(), l.makerAddress(),
                l.unitAmount(), l.unitName(), l.careName(), l.careAddress(), l.carePhone(), l.careEmail());
        long id = editor.create(new CatalogueEditor.Text(department, s.name, s.summary, s.facts, s.dispatchDays, 7, label,
                s.tax == null ? new Tax("", null) : s.tax, s.tags));
        addColours(catalogue.product(id).orElseThrow(), s);
        editor.state(id, State.LIVE);
    }

    /**
     * A sample product without any tax gets the HSN code and GST rate suggested for it, which the owner's accountant checks
     * (docs/tax-codes.md). One that has some, even only an HSN code, keeps what it has.
     */
    private void addTax(long id, Sample s) {
        var p = catalogue.product(id).orElseThrow();
        if (s.tax == null || !p.tax().hsn().isEmpty() || p.tax().gstRate() != null) {
            return;
        }
        editor.change(id, p.version(), new CatalogueEditor.Text(p.category().id(), p.name(), p.summary(), p.facts(),
                p.dispatchDays(), p.returnDays(), p.label(), s.tax, p.tags()));
    }

    /** Adds the colours this product has never had. */
    private void addColours(Product p, Sample s) throws IOException {
        var known = p.variants().stream().map(Product.Variant::colour).collect(Collectors.toSet());
        var more = s.colours.stream().filter(c -> !known.contains(c.name)).toList();
        if (more.isEmpty()) {
            return;
        }
        var choices = new ArrayList<CatalogueEditor.Choice>();
        p.activeVariants().forEach(v -> choices.add(new CatalogueEditor.Choice(v.sku(), v.colour(), v.colourHex(), v.size(), v.mrp())));
        for (var c : more) {
            for (var size : s.sizes.isEmpty() ? List.of("") : s.sizes) {
                var sku = (p.slug() + "-" + c.name + (size.isEmpty() ? "" : "-" + size)).toUpperCase(Locale.ROOT).replace(' ', '-');
                choices.add(new CatalogueEditor.Choice(sku, c.name, c.hex, size, s.mrp));
            }
            editor.addPhoto(p.id(), media.addPhoto(file(c.photo)).id(), c.name, c.alt);
        }
        editor.choices(p.id(), choices);
        for (var v : catalogue.product(p.id()).orElseThrow().activeVariants()) {
            for (var c : more) {
                if (c.name.equals(v.colour())) {
                    for (var past : s.prices) {
                        prices.set(v.id(), past.price, clock.instant().minus(Duration.ofDays(past.daysAgo)));
                    }
                    stock.set(v.id(), s.soldOutSizes.contains(v.size()) ? 0 : c.left);
                }
            }
        }
    }

    /**
     * A colour that still has only its first photo gets the other photos of the samples, after it. A colour whose photos
     * somebody has changed in the admin is left as it is, and so is one that still has an earlier first photo (see
     * renewPhotos), as the others show the new one.
     */
    private void addPhotos(long id, Sample s) throws IOException {
        if (s.colours.stream().allMatch(c -> c.more == null || c.more.isEmpty())) {
            return;
        }
        var photos = catalogue.product(id).orElseThrow().photos();
        for (var c : s.colours) {
            var own = photos.stream().filter(x -> x.colour().equals(c.name)).toList();
            if (c.more != null && own.size() == 1 && (c.was == null || own.getFirst().alt().equals(c.alt))) {
                for (var shot : c.more) {
                    editor.addPhoto(id, media.addPhoto(file(shot.photo)).id(), c.name, shot.alt);
                }
            }
        }
    }

    /**
     * The first photo of a colour that is still the earlier sample photo becomes the new one, in the same place. A
     * colour with more photos, or whose photo somebody changed, is left as it is. The old file stays, as old orders may
     * show it.
     */
    private void renewPhotos(long id, Sample s) throws IOException {
        for (var c : s.colours) {
            var photos = catalogue.product(id).orElseThrow().photos();
            var own = photos.stream().filter(x -> x.colour().equals(c.name)).toList();
            if (c.was == null || own.size() != 1 || !own.getFirst().alt().equals(c.was.text)) {
                continue;
            }
            var old = own.getFirst();
            var stored = media.photos(List.of(old.media())).get(old.media());
            if (stored == null || !stored.tone().equals(c.was.tone)) {
                continue;
            }
            editor.addPhoto(id, media.addPhoto(file(c.photo)).id(), c.name, c.alt);
            var before = photos.stream().map(Product.Photo::id).collect(Collectors.toSet());
            var added = catalogue.product(id).orElseThrow().photos().stream().filter(x -> !before.contains(x.id()))
                    .findFirst().orElseThrow();
            editor.removePhoto(id, old.id());
            editor.orderPhotos(id, photos.stream().map(x -> x.id() == old.id() ? added.id() : x.id()).toList());
            log.info("The sample photo of {} in {} is the new one", s.name, c.name);
        }
    }

    /** The video that is still the earlier sample film goes, and the new one comes in its place (in addVideo). */
    private void renewVideo(long id, Sample s) {
        var was = s.video == null ? null : s.video.was;
        if (was == null || !media.canFilm()) {
            return;
        }
        var videos = catalogue.product(id).orElseThrow().videos();
        if (videos.size() != 1 || !videos.getFirst().caption().equals(was.text)) {
            return;
        }
        var poster = media.photos(List.of(videos.getFirst().poster())).get(videos.getFirst().poster());
        if (poster != null && poster.tone().equals(was.tone)) {
            editor.removeVideo(id, videos.getFirst().id());
            log.info("The sample film of {} is the new one", s.name);
        }
    }

    /** A sample product without a 3D model gets the one of the samples, as a video comes back. */
    private void addModel(Product p, Sample s) throws IOException {
        if (s.model != null && p.model() == null) {
            try (var in = new ClassPathResource("sample/" + s.model.file).getInputStream()) {
                editor.setModel(p.id(), media.addModel(in).id(), s.model.alt);
            }
        }
    }

    /** A computer without ffmpeg has a shop without videos; nothing else is missing. */
    private void addVideo(Product p, Sample s) throws IOException {
        if (s.video != null && p.videos().isEmpty() && media.canFilm()) {
            try (var in = new ClassPathResource("sample/" + s.video.file).getInputStream()) {
                var made = media.addVideo(in);
                editor.addVideo(p.id(), made.video().id(), made.poster().id(), s.video.caption);
            }
        }
    }

    private static String text(String name) throws IOException {
        return new String(file(name), StandardCharsets.UTF_8);
    }

    private static byte[] file(String name) throws IOException {
        return new ClassPathResource("sample/" + name).getContentAsByteArray();
    }
}

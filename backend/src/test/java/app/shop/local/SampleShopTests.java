package app.shop.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.List;

import javax.imageio.ImageIO;

import app.shop.ShopTest;
import app.shop.catalogue.Catalogue;
import app.shop.catalogue.CatalogueEditor;
import app.shop.catalogue.Product;
import app.shop.media.MediaStore;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/** The invented products of the laptop and of the private test website. Every test is undone after it. */
@ShopTest
@Transactional
class SampleShopTests {

    private static final String MUG = "chai-mug-320-ml";

    @Autowired
    SampleShop samples;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Catalogue catalogue;

    @Autowired
    CatalogueEditor editor;

    @Autowired
    MediaStore media;

    record Tax(String hsn, @Nullable BigDecimal rate) {}

    @Test
    void whileNoProductHasAnythingThatGoesWithItEachSampleGetsItsOwnAndAListOfTheTeamStays() throws Exception {
        var headphones = List.of("rainproof-backpack-24-l", "steel-bottle-750-ml", "everyday-shoes",
                "reading-lamp-warm-light");
        assertThat(goesWith("wireless-headphones")).isEqualTo(headphones);
        var counts = jdbc.sql("select count(*) from goes_with group by product_id").query(Long.class).list();
        assertThat(counts).as("every sample product, with 3 to 6").hasSize(12).allSatisfy(n -> assertThat(n).isBetween(3L, 6L));

        jdbc.sql("delete from goes_with").update();
        start();
        assertThat(goesWith("wireless-headphones")).isEqualTo(headphones);

        // once the team has made a list, even an empty one for some product, the samples leave all of them as they are
        jdbc.sql("delete from goes_with where product_id = (select id from product where slug = 'wireless-headphones')")
                .update();
        start();
        assertThat(goesWith("wireless-headphones")).isEmpty();
    }

    @Test
    void aSampleWithoutTaxGetsTheOneSuggestedForItAndOneWithItsOwnKeepsIt() throws Exception {
        // none at all: the suggestion, for the accountant to check
        taxed("", null);
        start();
        assertThat(tax().hsn()).isEqualTo("6912");
        assertThat(tax().rate()).isEqualByComparingTo("5");

        // somebody wrote only the HSN code, or only a rate: that stays as it is
        taxed("691200", null);
        start();
        assertThat(tax()).isEqualTo(new Tax("691200", null));

        taxed("", new BigDecimal("18"));
        start();
        assertThat(tax().hsn()).isEmpty();
        assertThat(tax().rate()).isEqualByComparingTo("18");
    }

    @Test
    void fiveSampleProductsHaveA3dModelInTheColoursTheyAreSoldInAndOneTakenAwayComesBack() throws Exception {
        var modelled = jdbc.sql("""
                select p.slug from product_model m join product p on p.id = m.product_id order by p.slug
                """).query(String.class).list();
        assertThat(modelled).containsExactly("everyday-shoes", "fitness-watch", "reading-lamp-warm-light",
                "steel-bottle-750-ml", "table-plant-with-clay-pot");
        for (var slug : modelled) {
            var p = catalogue.live(slug).orElseThrow();
            var model = media.models(List.of(p.model().media())).get(p.model().media());
            assertThat(model.variants()).as(slug).containsExactlyInAnyOrderElementsOf(
                    p.variants().stream().map(v -> v.colour()).distinct().toList());
            assertThat(p.model().alt()).as(slug).startsWith("3D model of the ");
        }

        long bottle = catalogue.live("steel-bottle-750-ml").orElseThrow().id();
        editor.removeModel(bottle);
        start();
        assertThat(catalogue.product(bottle).orElseThrow().model()).isNotNull();
    }

    @Test
    void anEarlierSamplePhotoBecomesTheNewOneInItsPlaceOnceAndOneSomebodyChangedStays() throws Exception {
        var bottle = catalogue.live("steel-bottle-750-ml").orElseThrow();
        long id = bottle.id();
        // as a shop from before the new photos has them: only the earlier photo in each colour, the same in teal,
        // with other words in orange, and in black with the earlier words but another photo
        for (var photo : bottle.photos()) {
            editor.removePhoto(id, photo.id());
        }
        editor.addPhoto(id, media.addPhoto(plain(0x018287)).id(), "Orange", "Our orange bottle");
        editor.addPhoto(id, media.addPhoto(plain(0xd05f43)).id(), "Teal", "Water bottle in teal");
        editor.addPhoto(id, media.addPhoto(plain(0x123456)).id(), "Black", "Water bottle in black");
        start();

        var photos = catalogue.product(id).orElseThrow().photos();
        assertThat(photos).extracting(Product.Photo::alt).containsExactly("Our orange bottle",
                "Steel water bottle in teal, with a carry loop on its cap", "Water bottle in black",
                "Cap and carry loop of the water bottle in teal, close up");
        assertThat(photos).extracting(Product.Photo::colour).containsExactly("Orange", "Teal", "Black", "Teal");

        start();
        assertThat(catalogue.product(id).orElseThrow().photos()).isEqualTo(photos);
    }

    @Test
    void theEarlierSampleFilmBecomesTheNewOneAndOneSomebodyChangedStays() throws Exception {
        assumeTrue(System.getenv("CI") != null || media.canFilm());
        var watch = catalogue.live("fitness-watch").orElseThrow();
        var lamp = catalogue.live("reading-lamp-warm-light").orElseThrow();
        // the film of an earlier shop: the earlier words, and a first picture of the earlier tone
        var film = watch.videos().getFirst();
        editor.removeVideo(watch.id(), film.id());
        editor.addVideo(watch.id(), film.media(), media.addPhoto(plain(0xc75a3f)).id(),
                "Steps, sleep and heart rate, a week on one charge.");
        // the earlier words, but somebody's own film
        var lamps = lamp.videos().getFirst();
        editor.removeVideo(lamp.id(), lamps.id());
        editor.addVideo(lamp.id(), lamps.media(), media.addPhoto(plain(0x123456)).id(),
                "Tap once to read, tap again to sleep.");
        start();

        assertThat(catalogue.product(watch.id()).orElseThrow().videos()).singleElement().satisfies(v -> {
            assertThat(v.caption()).isEqualTo("The watch turns once around, in blue, pink and black.");
            assertThat(v.media()).isNotEqualTo(film.media());
        });
        assertThat(catalogue.product(lamp.id()).orElseThrow().videos()).singleElement()
                .satisfies(v -> assertThat(v.caption()).isEqualTo("Tap once to read, tap again to sleep."));
    }

    /** A photo in one colour, which is then its tone. */
    private static byte[] plain(int rgb) {
        var image = new BufferedImage(600, 600, BufferedImage.TYPE_INT_RGB);
        var paint = image.createGraphics();
        paint.setColor(new Color(rgb));
        paint.fillRect(0, 0, 600, 600);
        paint.dispose();
        var out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    /** As when the shop starts again. */
    private void start() throws Exception {
        samples.run(new DefaultApplicationArguments());
    }

    /** What goes well with a product, as the web addresses of the others, in their order. */
    private List<String> goesWith(String slug) {
        return jdbc.sql("""
                select o.slug from goes_with g join product p on p.id = g.product_id join product o on o.id = g.other_id
                where p.slug = :slug order by g.position
                """).param("slug", slug).query(String.class).list();
    }

    private void taxed(String hsn, @Nullable BigDecimal rate) {
        jdbc.sql("update product set hsn = :hsn, gst_rate = :rate where slug = :slug").param("hsn", hsn)
                .param("rate", rate, java.sql.Types.NUMERIC).param("slug", MUG).update();
    }

    private Tax tax() {
        return jdbc.sql("select hsn, gst_rate from product where slug = :slug").param("slug", MUG)
                .query((rs, n) -> new Tax(rs.getString("hsn"), rs.getBigDecimal("gst_rate"))).single();
    }
}

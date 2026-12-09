package app.shop.local;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import app.shop.ShopTest;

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

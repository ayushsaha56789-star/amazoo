package app.shop.local;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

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

    private void taxed(String hsn, @Nullable BigDecimal rate) {
        jdbc.sql("update product set hsn = :hsn, gst_rate = :rate where slug = :slug").param("hsn", hsn)
                .param("rate", rate, java.sql.Types.NUMERIC).param("slug", MUG).update();
    }

    private Tax tax() {
        return jdbc.sql("select hsn, gst_rate from product where slug = :slug").param("slug", MUG)
                .query((rs, n) -> new Tax(rs.getString("hsn"), rs.getBigDecimal("gst_rate"))).single();
    }
}

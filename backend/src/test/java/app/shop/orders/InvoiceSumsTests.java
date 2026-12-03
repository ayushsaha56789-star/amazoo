package app.shop.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;

import app.shop.orders.Invoices.Seller;
import app.shop.orders.Invoices.Split;

import org.junit.jupiter.api.Test;

/**
 * The sums of an invoice. Prices include the tax, so the tax in an amount is amount × rate / (100 + rate): split in
 * two equal halves within a state, rounded to the paisa, and whole as integrated tax to another state.
 */
class InvoiceSumsTests {

    private static final Seller KARNATAKA = new Seller("Asha Traders", "Bengaluru", "29ABCDE1234F1Z5");
    private static final Seller CHANDIGARH = new Seller("Asha Traders", "Chandigarh", "04ABCDE1234F1Z5");
    private static final Seller UNREGISTERED = new Seller("Amazoo", "", "");

    @Test
    void theYearRunsFromAprilToMarchAsTheDaysAreInIndia() {
        assertThat(Invoices.year(Instant.parse("2026-04-01T00:00:00+05:30"))).isEqualTo("26-27");
        assertThat(Invoices.year(Instant.parse("2027-03-31T23:59:59+05:30"))).isEqualTo("26-27");
        // still 31 March in London, already 1 April in India
        assertThat(Invoices.year(Instant.parse("2027-03-31T19:00:00Z"))).isEqualTo("27-28");
        assertThat(Invoices.year(Instant.parse("2027-01-15T12:00:00Z"))).isEqualTo("26-27");
        assertThat(Invoices.year(Instant.parse("2099-12-01T12:00:00Z"))).isEqualTo("99-00");
    }

    @Test
    void theTaxIsSplitByWhereTheParcelGoes() {
        assertThat(Invoices.split(UNREGISTERED, "29")).isEqualTo(Split.NONE);
        assertThat(Invoices.split(KARNATAKA, "29")).isEqualTo(Split.STATE);
        assertThat(Invoices.split(KARNATAKA, "27")).isEqualTo(Split.INTEGRATED);
        assertThat(Invoices.split(KARNATAKA, null)).isEqualTo(Split.INTEGRATED);
        assertThat(Invoices.split(CHANDIGARH, "04")).isEqualTo(Split.TERRITORY);
        assertThat(Invoices.split(CHANDIGARH, "03")).isEqualTo(Split.INTEGRATED);
        assertThat(Split.STATE.taxes()).containsExactly("CGST", "SGST");
        assertThat(Split.TERRITORY.taxes()).containsExactly("CGST", "UTGST");
        assertThat(Split.INTEGRATED.taxes()).containsExactly("IGST");
        assertThat(Split.NONE.taxes()).isEmpty();
    }

    @Test
    void withinAStateEachHalfIsRoundedToThePaisa() {
        var even = row(Split.STATE, "236.00", "18");
        assertThat(even.taxable()).isEqualByComparingTo("200.00");
        assertThat(even.central()).isEqualByComparingTo("18.00");
        assertThat(even.state()).isEqualByComparingTo("18.00");
        assertThat(even.integrated()).isZero();

        // 299 × 18 / 236 = 22.805...: each half is 22.81, and the taxable value is what is left
        var odd = row(Split.STATE, "299.00", "18");
        assertThat(odd.central()).isEqualByComparingTo("22.81");
        assertThat(odd.state()).isEqualByComparingTo("22.81");
        assertThat(odd.taxable()).isEqualByComparingTo("253.38");

        // the delivery at 5%: 49 × 5 / 210 = 1.166...
        var delivery = row(Split.TERRITORY, "49.00", "5");
        assertThat(delivery.central()).isEqualByComparingTo("1.17");
        assertThat(delivery.state()).isEqualByComparingTo("1.17");
        assertThat(delivery.taxable()).isEqualByComparingTo("46.66");
    }

    @Test
    void toAnotherStateTheTaxIsWhole() {
        // 299 × 18 / 118 = 45.610...
        var row = row(Split.INTEGRATED, "299.00", "18");
        assertThat(row.integrated()).isEqualByComparingTo("45.61");
        assertThat(row.taxable()).isEqualByComparingTo("253.39");
        assertThat(row.central()).isZero();
        assertThat(row.state()).isZero();

        var free = row(Split.INTEGRATED, "120.00", "0");
        assertThat(free.integrated()).isZero();
        assertThat(free.taxable()).isEqualByComparingTo("120.00");
    }

    @Test
    void withoutAGstinThereIsNoTax() {
        var row = row(Split.NONE, "299.00", "18");
        assertThat(row.rate()).isNull();
        assertThat(row.taxable()).isEqualByComparingTo("299.00");
        assertThat(row.central().add(row.state()).add(row.integrated())).isZero();
        assertThat(row.amount()).isEqualByComparingTo("299.00");
    }

    private static Invoices.Row row(Split split, String amount, String rate) {
        var money = new BigDecimal(amount);
        return Invoices.row(split, "Chai mug", "Blue", "6912", 1, money, money, new BigDecimal(rate));
    }
}

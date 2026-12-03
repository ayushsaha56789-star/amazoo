package app.shop.papers;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

/** An amount in words, as an invoice in India writes it: in crores, lakhs and thousands, with the paise. */
class WordsTests {

    @Test
    void rupeesAndPaise() {
        assertThat(Words.rupees(new BigDecimal("295.76")))
                .isEqualTo("Rupees Two Hundred Ninety Five and Seventy Six Paise Only");
        assertThat(Words.rupees(new BigDecimal("349.00"))).isEqualTo("Rupees Three Hundred Forty Nine Only");
        assertThat(Words.rupees(new BigDecimal("18"))).isEqualTo("Rupees Eighteen Only");
        assertThat(Words.rupees(new BigDecimal("0.50"))).isEqualTo("Rupees Fifty Paise Only");
        assertThat(Words.rupees(BigDecimal.ZERO)).isEqualTo("Rupees Zero Only");
        assertThat(Words.rupees(new BigDecimal("1.005"))).isEqualTo("Rupees One and One Paise Only");
    }

    @Test
    void lakhsAndCrores() {
        assertThat(Words.rupees(new BigDecimal("1000"))).isEqualTo("Rupees One Thousand Only");
        assertThat(Words.rupees(new BigDecimal("4999"))).isEqualTo("Rupees Four Thousand Nine Hundred Ninety Nine Only");
        assertThat(Words.rupees(new BigDecimal("100000"))).isEqualTo("Rupees One Lakh Only");
        assertThat(Words.rupees(new BigDecimal("1234567.80")))
                .isEqualTo("Rupees Twelve Lakh Thirty Four Thousand Five Hundred Sixty Seven and Eighty Paise Only");
        assertThat(Words.rupees(new BigDecimal("12345678")))
                .isEqualTo("Rupees One Crore Twenty Three Lakh Forty Five Thousand Six Hundred Seventy Eight Only");
        assertThat(Words.rupees(new BigDecimal("1000000000"))).isEqualTo("Rupees One Hundred Crore Only");
    }
}

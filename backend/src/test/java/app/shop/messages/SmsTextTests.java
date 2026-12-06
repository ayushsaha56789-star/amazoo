package app.shop.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The list of texts, as they are registered on the DLT platform: plain characters, the name of the shop in the words,
 * {#var#} where they change, and a text that keeps to its template, as the platform checks it on the way.
 */
class SmsTextTests {

    private static final Pattern PLAIN = Pattern.compile("[\\x20-\\x7E]+");
    private static final Pattern SLOT = Pattern.compile("\\{([a-z]+)\\}");

    @ParameterizedTest
    @EnumSource(SmsText.class)
    void everyTextIsInPlainCharactersAndFitsItsTemplate(SmsText text) {
        assertThat(text.words()).matches(PLAIN).doesNotContain("`").doesNotContain("#var#").contains("{shop}");
        assertThat(text.title()).isNotBlank();
        assertThat(text.purpose()).isIn("sign-in", "order", "back-in-stock", "price-alert", "complaint");

        var template = text.template("Amazoo");
        assertThat(template).matches(PLAIN).doesNotContain("{shop}").contains("Amazoo");
        long changing = SLOT.matcher(text.words()).results().filter(slot -> !slot.group(1).equals("shop")).count();
        assertThat(template.split(Pattern.quote(SmsText.VARIABLE), -1)).hasSize((int) changing + 1);

        var example = text.example("Amazoo");
        assertThat(example).matches(PLAIN).doesNotContain("{");
        assertThat(SmsText.fits(template, example)).isTrue();
        // other words do not fit: not one more space, and not another name of the shop
        assertThat(SmsText.fits(template, example + " ")).isFalse();
        assertThat(SmsText.fits(text.template("Zoomart"), example)).isFalse();
    }

    @Test
    void everyTextHasItsOwnTitle() {
        assertThat(Arrays.stream(SmsText.values()).map(SmsText::title)).doesNotHaveDuplicates();
    }

    @Test
    void aTextGetsItsValuesAndTheEmailTheSameWordsWithRupees() {
        var placed = SmsText.ORDER_PLACED.with("order", "123-456-789", "day", "Friday 4 December", "amount", "₹1,299");
        assertThat(placed.sms("Amazoo")).isEqualTo("Amazoo: order 123-456-789 is placed. It arrives by Friday 4 December."
                + " Please pay Rs. 1,299 in cash when it comes.");
        assertThat(placed.email("Amazoo")).isEqualTo("Amazoo: order 123-456-789 is placed. It arrives by Friday 4"
                + " December. Please pay ₹1,299 in cash when it comes.");
        assertThat(placed.smsValues()).containsExactly("123-456-789", "Friday 4 December", "Rs. 1,299");
        assertThat(SmsText.fits(SmsText.ORDER_PLACED.template("Amazoo"), placed.sms("Amazoo"))).isTrue();
    }

    @Test
    void aLongValueIsCutShortInTheTextButNotInTheEmail() {
        var name = "Cotton kurta with long sleeves, Indigo, size XL,";
        var back = SmsText.BACK_IN_STOCK.with("thing", name);
        assertThat(back.smsValues()).containsExactly("Cotton kurta with long slee...");
        assertThat(back.smsValues().getFirst()).hasSize(SmsText.LONGEST_VALUE);
        assertThat(back.sms("Amazoo")).isEqualTo("Good news from Amazoo: Cotton kurta with long slee... can be bought again."
                + " This is the one message you asked for.");
        assertThat(back.email("Amazoo")).contains(name);
        assertThat(SmsText.fits(SmsText.BACK_IN_STOCK.template("Amazoo"), back.sms("Amazoo"))).isTrue();
    }

    @Test
    void aTextNeedsAValueForEachOfItsPlaces() {
        assertThatThrownBy(() -> SmsText.ORDER_PLACED.with("order", "123-456-789"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SmsText.ORDER_DELIVERED.with("order", "1", "day", "Friday"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SmsText.ORDER_DELIVERED.with("order"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(SmsText.SIGN_IN_CODE.code()).isTrue();
        assertThat(SmsText.ORDER_PLACED.code()).isFalse();
    }

    @Test
    void wordsKeepToWhatAPhoneShowsWithoutUnicode() {
        assertThat(SmsText.forSms("Café “Delhi” – the ‘best’ 😀 one")).isEqualTo("Cafe \"Delhi\" - the 'best' one");
        assertThat(SmsText.forSms("₹499")).isEqualTo("Rs. 499");
        assertThat(SmsText.forSms("two\nlines")).isEqualTo("two lines");
        assertThat(SmsText.forSms("a `quote`")).isEqualTo("a 'quote'");
        assertThat(SmsText.forSms("x".repeat(40), 30)).hasSize(30).endsWith("...");
        assertThat(SmsText.forSms("short", 30)).isEqualTo("short");
    }

    @Test
    void aTemplateIsMatchedAsTheDltPlatformDoes() {
        assertThat(SmsText.fits("Hi {#var#}, bye", "Hi Asha, bye")).isTrue();
        assertThat(SmsText.fits("Hi {#var#}, bye", "Hi , bye")).isTrue();
        assertThat(SmsText.fits("Hi {#var#}, bye", "Hi " + "x".repeat(31) + ", bye")).isFalse();
        assertThat(SmsText.fits("Hi {#var#}, bye", "Hi a\nb, bye")).isFalse();
        // what looks like a regular expression is only words
        assertThat(SmsText.fits("Pay Rs. {#var#} (cash)", "Pay Rs. 5 (cash)")).isTrue();
        assertThat(SmsText.fits("Pay Rs. {#var#} (cash)", "Pay RsX 5 (cash)")).isFalse();
        assertThat(SmsText.named("ORDER_PLACED")).contains(SmsText.ORDER_PLACED);
        assertThat(SmsText.named("order_placed")).isEmpty();
    }
}

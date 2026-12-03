package app.shop.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import app.shop.platform.Refused;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The rules of the sign-in codes that need no database: numbers, codes as typed, networks and waits in words. */
class CodesTests {

    @ParameterizedTest
    @ValueSource(strings = {"9876543210", "98765 43210", "098765-43210", "+91 98765 43210", "919876543210",
        "0091 98765 43210", "(+91) 98765.43210", "९८७६५ ४३२१०"})
    void aNumberAsPeopleTypeIt(String typed) {
        var phone = Phone.of(typed);
        assertThat(phone.number()).isEqualTo("+919876543210");
        assertThat(phone.shown()).isEqualTo("+91 98765 43210");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "12345", "5876543210", "98765432100", "9876543210x", "+1 98765 43210 1", "abc"})
    void whatIsNoMobileNumber(String typed) {
        assertThatThrownBy(() -> Phone.of(typed)).isInstanceOf(Refused.class)
                .hasMessage("Type a 10-digit mobile number, such as 98765 43210.");
    }

    @Test
    void aCodeAsTyped() {
        assertThat(Codes.digits("123456")).isEqualTo("123456");
        assertThat(Codes.digits(" 123 456 ")).isEqualTo("123456");
        assertThat(Codes.digits("123-456")).isEqualTo("123456");
        assertThat(Codes.digits("१२३४५६")).isEqualTo("123456");
        assertThat(Codes.digits("12a456")).isEmpty();
        assertThat(Codes.digits(null)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "203.0.113.7 | 203.0.113.7",
        "' 203.0.113.7 ' | 203.0.113.7",
        "::ffff:203.0.113.7 | 203.0.113.7",
        "2001:db8:1:2::1 | 2001:db8:1:2::/64",
        "2001:0DB8:0001:0002:aaaa:bbbb:cccc:dddd | 2001:db8:1:2::/64",
        "[2001:db8:1:2::5] | 2001:db8:1:2::/64",
        "fe80::1%eth0 | fe80:0:0:0::/64",
        "2001:db8:: | 2001:db8:0:0::/64",
        "::1 | 0:0:0:0::/64",
        "1:2:3 | 1:2:3",
        "1::2::3 | 1::2::3",
        "1:2:3:4:5:6:7::8 | 1:2:3:4:5:6:7::8",
        "gggg::1 | gggg::1"})
    void aHomeIsOneNetwork(String address, String network) {
        assertThat(Codes.network(address)).isEqualTo(network);
    }

    @Test
    void theLaptopItselfIsKnownByItsAddress() {
        assertThat(Codes.loopback("127.0.0.1")).isTrue();
        assertThat(Codes.loopback("127.8.9.10")).isTrue();
        assertThat(Codes.loopback("::1")).isTrue();
        assertThat(Codes.loopback("[::1]")).isTrue();
        assertThat(Codes.loopback("0:0:0:0:0:0:0:1")).isTrue();
        assertThat(Codes.loopback("::ffff:127.0.0.1")).isTrue();
        assertThat(Codes.loopback("128.0.0.1")).isFalse();
        assertThat(Codes.loopback("1127.0.0.1")).isFalse();
        assertThat(Codes.loopback("203.0.113.7")).isFalse();
        assertThat(Codes.loopback("::2")).isFalse();
    }

    @Test
    void aWaitInWordsIsRoundedUp() {
        assertThat(Codes.words(Duration.ZERO)).isEqualTo("1 second");
        assertThat(Codes.words(Duration.ofMillis(1))).isEqualTo("1 second");
        assertThat(Codes.words(Duration.ofSeconds(30))).isEqualTo("30 seconds");
        assertThat(Codes.words(Duration.ofMillis(59_001))).isEqualTo("1 minute");
        assertThat(Codes.words(Duration.ofSeconds(61))).isEqualTo("2 minutes");
        assertThat(Codes.words(Duration.ofMinutes(59))).isEqualTo("59 minutes");
        assertThat(Codes.words(Duration.ofSeconds(59 * 60 + 1))).isEqualTo("1 hour");
        assertThat(Codes.words(Duration.ofSeconds(79_890))).isEqualTo("23 hours");
    }
}

package app.shop.staff;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The codes of the phone apps, checked against the examples of the standard (RFC 6238, with six digits). */
class TotpTests {

    private static final byte[] SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

    @ParameterizedTest
    @CsvSource({"59, 287082", "1111111109, 081804", "1111111111, 050471", "1234567890, 005924", "2000000000, 279037",
        "20000000000, 353130"})
    void theCodesOfTheStandard(long seconds, String code) {
        var at = Instant.ofEpochSecond(seconds);
        assertThat(Totp.digits(SECRET, Totp.step(at))).isEqualTo(code);
        assertThat(Totp.step(SECRET, code, at)).hasValue(Totp.step(at));
    }

    @Test
    void theSecretAsTheAppsWantItTypedIn() {
        assertThat(Totp.letters(SECRET)).isEqualTo("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
    }

    @Test
    void aCodeWorksHalfAMinuteEarlyOrLateButNotMore() {
        var now = Instant.ofEpochSecond(1_234_567_890);
        long step = Totp.step(now);
        assertThat(Totp.step(SECRET, Totp.digits(SECRET, step - 1), now)).hasValue(step - 1);
        assertThat(Totp.step(SECRET, Totp.digits(SECRET, step + 1), now)).hasValue(step + 1);
        assertThat(Totp.step(SECRET, Totp.digits(SECRET, step - 2), now)).isEmpty();
        assertThat(Totp.step(SECRET, Totp.digits(SECRET, step + 2), now)).isEmpty();
        assertThat(Totp.step(SECRET, "05924", now)).isEmpty();
        assertThat(Totp.step(SECRET, "0059245", now)).isEmpty();
        assertThat(Totp.step(SECRET, "abcdef", now)).isEmpty();
    }
}

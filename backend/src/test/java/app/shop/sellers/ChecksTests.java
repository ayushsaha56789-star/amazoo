package app.shop.sellers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

import app.shop.delivery.States;
import app.shop.platform.Refused;

import org.junit.jupiter.api.Test;

/** The checks of what a seller types, without a server: each says what is wrong, on the field where it is. */
class ChecksTests {

    private static final String CHARACTERS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    @Test
    void aPanHasFiveLettersFourDigitsALetterAndAFourthLetterThatSaysWhoHoldsIt() {
        assertThat(Checks.pan(" abc pk 1234 q ")).isEqualTo("ABCPK1234Q");
        for (var holder : "ABCFGHJLPT".toCharArray()) {
            assertThat(Checks.pan("ABC" + holder + "K1234Q")).isEqualTo("ABC" + holder + "K1234Q");
        }
        assertThat(message(() -> Checks.pan(null), "pan")).isEqualTo("Please type the PAN of the business.");
        assertThat(message(() -> Checks.pan("ABCPK1234"), "pan")).startsWith("A PAN has 10 characters");
        assertThat(message(() -> Checks.pan("ABCPK12345"), "pan")).startsWith("A PAN has 10 characters");
        assertThat(message(() -> Checks.pan("ABCPK1234Q1"), "pan")).startsWith("A PAN has 10 characters");
        assertThat(message(() -> Checks.pan("ABCXK1234Q"), "pan")).contains("4th letter");
        assertThat(message(() -> Checks.pan("ABCDK1234Q"), "pan")).contains("4th letter");
    }

    /** The mod-36 check of the GST portal: the 15th character of the sample GSTIN it publishes, from the 14 before. */
    @Test
    void theCheckCharacterIsTheOneOfTheGstPortal() {
        assertThat(Checks.checkCharacter("27AAPFU0939F1Z")).isEqualTo('V');
    }

    @Test
    void aGstinWithOneCharacterTypedWrongIsFound() {
        var random = ThreadLocalRandom.current();
        for (int n = 0; n < 200; n++) {
            var gstin = gstin("29", pan(random));
            assertThat(Checks.gstin(gstin, gstin.substring(2, 12), "Karnataka")).isEqualTo(gstin);
            int at = random.nextInt(15);
            char was = gstin.charAt(at);
            char typed;
            do {
                typed = CHARACTERS.charAt(random.nextInt(36));
            } while (typed == was);
            var wrong = gstin.substring(0, at) + typed + gstin.substring(at + 1);
            var first14 = wrong.substring(0, 14);
            assertThat(Checks.checkCharacter(first14)).as(wrong).isNotEqualTo(wrong.charAt(14));
        }
    }

    @Test
    void aGstinHoldsThePanAndTheCodeOfTheStateOfThePickUp() {
        var pan = "ABCFK1234Q";
        var gstin = gstin("29", pan);
        assertThat(Checks.gstin(" " + gstin.toLowerCase(Locale.ROOT) + " ", pan, "Karnataka")).isEqualTo(gstin);
        assertThat(message(() -> Checks.gstin("", pan, "Karnataka"), "gstin"))
                .isEqualTo("Please type the GSTIN of the business.");
        assertThat(message(() -> Checks.gstin(gstin.substring(0, 14), pan, "Karnataka"), "gstin"))
                .startsWith("A GSTIN has 15 characters");
        assertThat(message(() -> Checks.gstin(gstin.substring(0, 13) + "Y" + gstin.charAt(14), pan, "Karnataka"),
                "gstin")).startsWith("A GSTIN has 15 characters");
        var wrongEnd = gstin.substring(0, 14) + (gstin.charAt(14) == '0' ? '1' : '0');
        assertThat(message(() -> Checks.gstin(wrongEnd, pan, "Karnataka"), "gstin")).contains("typing mistake");
        assertThat(message(() -> Checks.gstin(gstin, "ABCFK1234R", "Karnataka"), "gstin")).contains("another PAN");
        assertThat(message(() -> Checks.gstin(gstin, pan, "Kerala"), "gstin"))
                .isEqualTo("This GSTIN is of Karnataka. Please type the GSTIN of the business in Kerala, where the"
                        + " courier picks up.");
        var nowhere = gstin("99", pan);
        assertThat(message(() -> Checks.gstin(nowhere, pan, "Kerala"), "gstin")).startsWith("This GSTIN has no state");
    }

    @Test
    void everyStateHasTheCodeOfItsGstins() {
        for (var state : States.ALL) {
            var code = States.gstCode(state).orElseThrow(() -> new AssertionError(state + " has no GST code"));
            assertThat(code).matches("[0-9]{2}");
            assertThat(States.ofGstCode(code)).hasValue(state);
            var gstin = gstin(code, "ABCFK1234Q");
            assertThat(Checks.gstin(gstin, "ABCFK1234Q", state)).isEqualTo(gstin);
        }
    }

    @Test
    void anIfscHasFourLettersAZeroAndSixMore() {
        assertThat(Checks.ifsc(" abcd0 12345x ")).isEqualTo("ABCD012345X");
        assertThat(message(() -> Checks.ifsc(null), "ifsc")).isEqualTo("Please type the IFSC of the branch.");
        assertThat(message(() -> Checks.ifsc("ABCD112345X"), "ifsc")).startsWith("An IFSC has 11");
        assertThat(message(() -> Checks.ifsc("ABC0012345X"), "ifsc")).startsWith("An IFSC has 11");
        assertThat(message(() -> Checks.ifsc("ABCD012345"), "ifsc")).startsWith("An IFSC has 11");
    }

    @Test
    void anAccountNumberHasNineToEighteenDigitsAndIsTypedTwice() {
        assertThat(Checks.account("1234 5678 9", "123456789")).isEqualTo("123456789");
        assertThat(Checks.account("123456789012345678", "123456789012345678")).isEqualTo("123456789012345678");
        assertThat(message(() -> Checks.account("", "123"), "account")).isEqualTo("Please type the account number.");
        assertThat(message(() -> Checks.account("12345678", "12345678"), "account")).contains("9 to 18 digits");
        assertThat(message(() -> Checks.account("1234567890123456789", "1234567890123456789"), "account"))
                .contains("9 to 18 digits");
        assertThat(message(() -> Checks.account("12345678A", "12345678A"), "account")).contains("9 to 18 digits");
        assertThat(message(() -> Checks.account("123456789", "123456780"), "accountAgain")).contains("not the same");
        assertThat(message(() -> Checks.account("123456789", null), "accountAgain")).contains("not the same");
    }

    @Test
    void aPinCodeHasSixDigitsAndAStateIsOneOfTheList() {
        assertThat(Checks.pin(" 560 001 ")).isEqualTo("560001");
        assertThat(message(() -> Checks.pin(""), "pin")).isEqualTo("Please type the PIN code.");
        assertThat(message(() -> Checks.pin("056001"), "pin")).isEqualTo("A PIN code has 6 digits.");
        assertThat(message(() -> Checks.pin("56001"), "pin")).isEqualTo("A PIN code has 6 digits.");
        assertThat(Checks.state("Karnataka")).isEqualTo("Karnataka");
        assertThat(message(() -> Checks.state("Atlantis"), "state")).isEqualTo("Please choose the state.");
        assertThat(message(() -> Checks.state(null), "state")).isEqualTo("Please choose the state.");
    }

    /** A GSTIN made up for a test: the state's code, the PAN, 1, Z and the character that fits. */
    static String gstin(String state, String pan) {
        var first14 = state + pan + "1Z";
        return first14 + Checks.checkCharacter(first14);
    }

    /** A PAN made up for a test, of a firm. */
    static String pan(ThreadLocalRandom random) {
        var b = new StringBuilder();
        for (int i = 0; i < 3; i++) {
            b.append((char) ('A' + random.nextInt(26)));
        }
        b.append('F').append((char) ('A' + random.nextInt(26)));
        b.append("%04d".formatted(random.nextInt(10_000)));
        return b.append((char) ('A' + random.nextInt(26))).toString();
    }

    private static String message(Runnable check, String field) {
        var refused = catchThrowableOfType(Refused.class, check::run);
        assertThat(refused).as("refused on %s", field).isNotNull();
        assertThat(refused.field()).isEqualTo(field);
        return refused.getMessage();
    }
}

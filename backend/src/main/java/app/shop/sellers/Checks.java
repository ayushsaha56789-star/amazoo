package app.shop.sellers;

import java.util.Locale;
import java.util.regex.Pattern;

import app.shop.delivery.States;
import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;

/**
 * The checks of what a seller types: the PAN, the GSTIN, the IFSC, the bank account number and the PIN code. Each takes
 * what was typed, leaves out spaces, writes letters as capitals, and gives it back as it is kept; or says what is wrong
 * with it. The page of the shop makes the same checks before it sends anything.
 */
public final class Checks {

    /**
     * Five letters, four digits, a letter. The fourth letter says who holds it: a company (C), a person (P), a firm (F),
     * a Hindu undivided family (H), an association of persons (A), a trust (T), a body of individuals (B), a local
     * authority (L), an artificial juridical person (J) or the government (G).
     */
    private static final Pattern PAN = Pattern.compile("[A-Z]{3}[ABCFGHJLPT][A-Z][0-9]{4}[A-Z]");
    /** The state's code, the PAN, the number of the registration in the state, Z, and a check character. */
    private static final Pattern GSTIN = Pattern.compile("[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]");
    private static final Pattern IFSC = Pattern.compile("[A-Z]{4}0[A-Z0-9]{6}");
    private static final Pattern ACCOUNT = Pattern.compile("[0-9]{9,18}");
    private static final Pattern PIN = Pattern.compile("[1-9][0-9]{5}");
    private static final String CHARACTERS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    private Checks() {}

    public static String pan(@Nullable String typed) {
        var pan = bare(typed).toUpperCase(Locale.ROOT);
        if (pan.isEmpty()) {
            throw new Refused("pan", "Please type the PAN of the business.");
        }
        if (pan.length() != 10 || !Pattern.matches("[A-Z]{5}[0-9]{4}[A-Z]", pan)) {
            throw new Refused("pan", "A PAN has 10 characters: 5 letters, 4 digits and a letter. The PAN card shows it.");
        }
        if (!PAN.matcher(pan).matches()) {
            throw new Refused("pan", "This is no PAN: its 4th letter is one of A, B, C, F, G, H, J, L, P and T.");
        }
        return pan;
    }

    /** The GSTIN of the business: of this PAN, and registered in the state the courier picks up from. */
    public static String gstin(@Nullable String typed, String pan, String state) {
        var gstin = bare(typed).toUpperCase(Locale.ROOT);
        if (gstin.isEmpty()) {
            throw new Refused("gstin", "Please type the GSTIN of the business.");
        }
        if (!GSTIN.matcher(gstin).matches()) {
            throw new Refused("gstin", "A GSTIN has 15 characters: 2 digits, the PAN of the business, a digit or a"
                    + " letter, Z, and one more. The GST certificate shows it.");
        }
        if (checkCharacter(gstin.substring(0, 14)) != gstin.charAt(14)) {
            throw new Refused("gstin", "This GSTIN has a typing mistake: its last character does not fit the others."
                    + " Please type it again from the GST certificate.");
        }
        if (!gstin.substring(2, 12).equals(pan)) {
            throw new Refused("gstin", "A GSTIN holds the PAN of the business, from its 3rd to its 12th character. This"
                    + " one holds another PAN.");
        }
        var code = gstin.substring(0, 2);
        if (!States.gstCode(state).map(code::equals).orElse(false)) {
            var of = States.ofGstCode(code).map(s -> " is of " + s).orElse(" has no state we know");
            throw new Refused("gstin", "This GSTIN" + of + ". Please type the GSTIN of the business in " + state
                    + ", where the courier picks up.");
        }
        return gstin;
    }

    public static String ifsc(@Nullable String typed) {
        var ifsc = bare(typed).toUpperCase(Locale.ROOT);
        if (ifsc.isEmpty()) {
            throw new Refused("ifsc", "Please type the IFSC of the branch.");
        }
        if (!IFSC.matcher(ifsc).matches()) {
            throw new Refused("ifsc", "An IFSC has 11 letters and digits, such as SBIN0001234. The cheque book and the"
                    + " passbook show it.");
        }
        return ifsc;
    }

    /** The account number, typed twice so that a typing mistake does not send the money to somebody else. */
    public static String account(@Nullable String typed, @Nullable String again) {
        var number = bare(typed);
        if (number.isEmpty()) {
            throw new Refused("account", "Please type the account number.");
        }
        if (!ACCOUNT.matcher(number).matches()) {
            throw new Refused("account", "An account number has 9 to 18 digits.");
        }
        if (!number.equals(bare(again))) {
            throw new Refused("accountAgain", "The two account numbers are not the same. Please type it again.");
        }
        return number;
    }

    public static String pin(@Nullable String typed) {
        var pin = bare(typed);
        if (pin.isEmpty()) {
            throw new Refused("pin", "Please type the PIN code.");
        }
        if (!PIN.matcher(pin).matches()) {
            throw new Refused("pin", "A PIN code has 6 digits.");
        }
        return pin;
    }

    public static String state(@Nullable String typed) {
        return States.named(typed == null ? "" : typed).orElseThrow(() -> new Refused("state", "Please choose the state."));
    }

    /**
     * The 15th character of a GSTIN, from the 14 before it: each counts as its place in 0-9 and A-Z, every second one
     * twice, and what the sums of their two base-36 digits add up to says the character that makes it a whole 36.
     * Tests make their GSTINs with it.
     */
    public static char checkCharacter(String first14) {
        int sum = 0;
        for (int i = 0; i < 14; i++) {
            int product = CHARACTERS.indexOf(first14.charAt(i)) * (i % 2 == 0 ? 1 : 2);
            sum += product / 36 + product % 36;
        }
        return CHARACTERS.charAt((36 - sum % 36) % 36);
    }

    private static String bare(@Nullable String typed) {
        return typed == null ? "" : typed.replaceAll("\\s+", "");
    }
}

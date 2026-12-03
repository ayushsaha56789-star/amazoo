package app.shop.customer;

import java.util.regex.Pattern;

import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;

/** An Indian mobile number, kept as +91 and its ten digits. */
public record Phone(String number) {

    private static final Pattern KEPT = Pattern.compile("\\+91[6-9][0-9]{9}");
    private static final Pattern MOBILE = Pattern.compile("[6-9][0-9]{9}");

    public Phone {
        if (!KEPT.matcher(number).matches()) {
            throw new IllegalArgumentException("Not a mobile number: " + number);
        }
    }

    /**
     * A number as people type it: 98765 43210, 098765-43210, +91 98765 43210, 919876543210, and in the digits of any
     * script, such as ९८७६५ ४३२१०.
     */
    public static Phone of(@Nullable String text) {
        var digits = new StringBuilder();
        boolean plus = false;
        for (int at = 0; text != null && at < text.length(); at = text.offsetByCodePoints(at, 1)) {
            int c = text.codePointAt(at);
            if (Character.isDigit(c)) {
                digits.append(Character.digit(c, 10));
            } else if (c == '+' && digits.isEmpty() && !plus) {
                plus = true;
            } else if (!Character.isWhitespace(c) && c != '-' && c != '.' && c != '(' && c != ')') {
                throw wrong();
            }
        }
        var number = digits.toString();
        if (plus || number.startsWith("0091")) {
            number = number.replaceFirst("^(00)?91", "");
        } else if (number.length() == 12 && number.startsWith("91")) {
            number = number.substring(2);
        } else if (number.length() == 11 && number.startsWith("0")) {
            number = number.substring(1);
        }
        if (!MOBILE.matcher(number).matches()) {
            throw wrong();
        }
        return new Phone("+91" + number);
    }

    /** As people read it: +91 98765 43210. */
    public String shown() {
        return "+91 " + number.substring(3, 8) + " " + number.substring(8);
    }

    private static Refused wrong() {
        return new Refused("phone", "Type a 10-digit mobile number, such as 98765 43210.");
    }
}

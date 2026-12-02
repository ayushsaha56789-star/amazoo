package app.shop.staff;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Locale;
import java.util.OptionalLong;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** The six digits of an authenticator app, as RFC 6238 describes them. They change every 30 seconds. */
final class Totp {

    static final int SECRET_BYTES = 20;
    private static final int SECONDS = 30;
    private static final int MILLION = 1_000_000;
    private static final int LETTER_BITS = 5;
    private static final String LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private Totp() {}

    /** The half minute these digits belong to. The clocks may differ by half a minute. */
    static OptionalLong step(byte[] secret, String digits, Instant now) {
        long middle = step(now);
        var found = OptionalLong.empty();
        for (long step = middle - 1; step <= middle + 1; step++) {
            if (MessageDigest.isEqual(bytes(digits(secret, step)), bytes(digits))) {
                found = OptionalLong.of(step);
            }
        }
        return found;
    }

    static long step(Instant now) {
        return Math.floorDiv(now.getEpochSecond(), SECONDS);
    }

    static String digits(byte[] secret, long step) {
        try {
            var mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            var hash = ByteBuffer.wrap(mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(step).array()));
            int number = hash.getInt(hash.get(hash.limit() - 1) & 0xf) & Integer.MAX_VALUE;
            return String.format(Locale.ROOT, "%06d", number % MILLION);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The secret in letters, for the app and for typing it in by hand. Its bytes come out even, 5 bits to a letter. */
    static String letters(byte[] secret) {
        var text = new StringBuilder();
        int value = 0;
        int bits = 0;
        for (byte b : secret) {
            value = value << Byte.SIZE | b & 0xff;
            bits += Byte.SIZE;
            while (bits >= LETTER_BITS) {
                bits -= LETTER_BITS;
                text.append(LETTERS.charAt(value >> bits & 31));
                value &= (1 << bits) - 1;
            }
        }
        return text.toString();
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}

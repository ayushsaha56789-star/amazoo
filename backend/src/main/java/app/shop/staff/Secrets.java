package app.shop.staff;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** Things nobody can guess. The database only ever sees their hashes. */
final class Secrets {

    private static final SecureRandom RANDOM = new SecureRandom();
    /** No letters or digits that look alike. */
    private static final String CLEAR = "23456789abcdefghjkmnpqrstuvwxyz";
    private static final int CODE_LETTERS = 12;
    private static final int TOKEN_BYTES = 32;
    private static final int SPARES = 8;

    private Secrets() {}

    static byte[] bytes(int count) {
        var bytes = new byte[count];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    /** For a link. */
    static String token() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes(TOKEN_BYTES));
    }

    /** For typing in, such as k7mf-2xqp-9d4w. */
    static String code() {
        var text = new StringBuilder();
        for (int i = 0; i < CODE_LETTERS; i++) {
            text.append(i > 0 && i % 4 == 0 ? "-" : "").append(CLEAR.charAt(RANDOM.nextInt(CLEAR.length())));
        }
        return text.toString();
    }

    static List<String> spares() {
        return Stream.generate(Secrets::code).limit(SPARES).toList();
    }

    /** It does not matter how somebody writes a code: with spaces, in capitals, without the lines. */
    static String hashOfCode(String code) {
        return hash(code.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", ""));
    }

    static String hash(String text) {
        try {
            var hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

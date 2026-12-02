package app.shop.staff;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;

import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/** What a password must be like, and whether it is the right one. */
@Component
class Passwords {

    static final int LEAST = 12;
    /** Bcrypt looks at no more than this. */
    private static final int MOST_BYTES = 72;
    private static final int LEAST_DIFFERENT = 5;
    private static final int COST = 12;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(COST);
    private final String nobody = hashed(Secrets.token());

    /** Takes equally long when there is no such account, so the time tells nothing. */
    boolean fits(String password, @Nullable String hash) {
        boolean same = bytes(password) <= MOST_BYTES && encoder.matches(password, hash == null ? nobody : hash);
        return same && hash != null;
    }

    String hash(String field, String password, String email) {
        var name = email.replaceFirst("@.*", "");
        if (password.length() < LEAST) {
            throw new Refused(field,
                    "A password has at least " + LEAST + " letters. Three or four words are strong and easy to remember.");
        }
        if (bytes(password) > MOST_BYTES) {
            throw new Refused(field, "This password is too long. Please use fewer words.");
        }
        if (password.chars().distinct().count() < LEAST_DIFFERENT) {
            throw new Refused(field, "This password is easy to guess. Please use more different letters.");
        }
        if (name.length() > 3 && password.toLowerCase(Locale.ROOT).contains(name)) {
            throw new Refused(field, "Please leave your e-mail address out of the password.");
        }
        return hashed(password);
    }

    private String hashed(String password) {
        return Objects.requireNonNull(encoder.encode(password));
    }

    private static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }
}

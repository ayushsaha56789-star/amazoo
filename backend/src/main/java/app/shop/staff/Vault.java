package app.shop.staff;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

/**
 * Locks the secrets of the authenticator apps, so that a stolen copy of the database opens no door; and makes the
 * other secrets of the server from the same key (see {@link ServerSecrets}).
 */
@Component
class Vault {

    private static final int KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final String MAKE_ONE = " Make one with: openssl rand -base64 32";

    private final SecretKey key;

    Vault(StaffProperties properties) throws IOException {
        key = new SecretKeySpec(bytes(properties.key().isBlank() ? ownKey(properties.keyFile()) : properties.key()), "AES");
    }

    /** What is locked for one account opens for no other one. */
    byte[] lock(long account, byte[] secret) {
        var nonce = Secrets.bytes(NONCE_BYTES);
        var locked = run(Cipher.ENCRYPT_MODE, account, nonce, secret);
        var all = Arrays.copyOf(nonce, nonce.length + locked.length);
        System.arraycopy(locked, 0, all, nonce.length, locked.length);
        return all;
    }

    byte[] open(long account, byte[] locked) {
        return run(Cipher.DECRYPT_MODE, account, Arrays.copyOf(locked, NONCE_BYTES),
                Arrays.copyOfRange(locked, NONCE_BYTES, locked.length));
    }

    /**
     * A secret of its own for one use, made from the key with HMAC-SHA256. What it is made over starts with words no
     * locked secret starts with, so it never meets the locking of the secrets of the apps.
     */
    byte[] derive(String use) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getEncoded(), "HmacSHA256"));
            return mac.doFinal(("shop secret for: " + use).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The server cannot make its secrets", e);
        }
    }

    private byte[] run(int mode, long account, byte[] nonce, byte[] text) {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(("staff " + account).getBytes(StandardCharsets.US_ASCII));
            return cipher.doFinal(text);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The key of the staff accounts does not fit. Was SHOP_STAFF_KEY changed?", e);
        }
    }

    private static String ownKey(String file) throws IOException {
        if (file.isBlank()) {
            throw new IllegalStateException("SHOP_STAFF_KEY is missing." + MAKE_ONE);
        }
        var path = Path.of(file).toAbsolutePath().normalize();
        if (!Files.exists(path)) {
            Files.createDirectories(path.getParent());
            Files.writeString(path, Base64.getEncoder().encodeToString(Secrets.bytes(KEY_BYTES)));
        }
        return Files.readString(path);
    }

    private static byte[] bytes(String base64) {
        try {
            var bytes = Base64.getDecoder().decode(base64.strip());
            if (bytes.length == KEY_BYTES) {
                return bytes;
            }
        } catch (IllegalArgumentException e) {
            // said below, without the key in it
        }
        throw new IllegalStateException("The key of the staff accounts is not 32 bytes in base64." + MAKE_ONE);
    }
}

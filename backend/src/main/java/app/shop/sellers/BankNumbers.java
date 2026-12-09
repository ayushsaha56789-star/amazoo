package app.shop.sellers;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HexFormat;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import app.shop.staff.ServerSecrets;

import org.springframework.stereotype.Component;

/**
 * Locks the bank account numbers of sellers with a key of their own, made from the key of the server, so that a stolen
 * copy of the database does not show them. Each is locked with a new random start, so two equal numbers look different.
 */
@Component
class BankNumbers {

    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final byte[] WHAT = "seller bank account".getBytes(StandardCharsets.US_ASCII);

    private final SecretKey key;
    private final SecureRandom random = new SecureRandom();

    BankNumbers(ServerSecrets secrets) {
        key = new SecretKeySpec(HexFormat.of().parseHex(secrets.secret("seller bank accounts")), "AES");
    }

    byte[] lock(String number) {
        var nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        var locked = run(Cipher.ENCRYPT_MODE, nonce, number.getBytes(StandardCharsets.US_ASCII));
        var all = Arrays.copyOf(nonce, NONCE_BYTES + locked.length);
        System.arraycopy(locked, 0, all, NONCE_BYTES, locked.length);
        return all;
    }

    String open(byte[] locked) {
        return new String(run(Cipher.DECRYPT_MODE, Arrays.copyOf(locked, NONCE_BYTES),
                Arrays.copyOfRange(locked, NONCE_BYTES, locked.length)), StandardCharsets.US_ASCII);
    }

    private byte[] run(int mode, byte[] nonce, byte[] text) {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(WHAT);
            return cipher.doFinal(text);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The key of the server does not fit the bank accounts of sellers."
                    + " Was SHOP_STAFF_KEY changed?", e);
        }
    }
}

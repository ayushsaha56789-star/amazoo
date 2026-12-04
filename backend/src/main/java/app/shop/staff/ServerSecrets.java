package app.shop.staff;

import java.util.HexFormat;

import org.springframework.stereotype.Service;

/**
 * Secrets the server makes from its key (SHOP_STAFF_KEY), one for each use: the same after every start and on every
 * server of the shop, and none can be worked out from another, nor the key from any of them.
 */
@Service
public class ServerSecrets {

    private final Vault vault;

    ServerSecrets(Vault vault) {
        this.vault = vault;
    }

    /** The secret of one use, such as "networks", as 64 hexadecimal digits. */
    public String secret(String use) {
        return HexFormat.of().formatHex(vault.derive(use));
    }
}

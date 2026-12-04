package app.shop.staff;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param key     32 bytes in base64. They lock the secrets of the authenticator apps, and are in no copy of the database
 * @param keyFile where a laptop keeps the key it has made for itself
 * @param rescue  the e-mail address of an owner who can no longer sign in: the next start writes a new link into the
 *                log, once while it stays
 */
@ConfigurationProperties("shop.staff")
record StaffProperties(@DefaultValue("") String key, @DefaultValue("") String keyFile, @DefaultValue("") String rescue) {}

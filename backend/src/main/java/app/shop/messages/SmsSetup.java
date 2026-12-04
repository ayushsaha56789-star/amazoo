package app.shop.messages;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How texts leave this server: the web address of the SMS service the owner signed up with, as its own page explains
 * it, with places such as {to} and {text} for what changes. Only ever set on the server (SHOP_SMS_URL and the others),
 * never in the admin: the key of the service is in it. See docs/texts-and-emails.md.
 *
 * @param url  where a text is sent; without "body", it is asked for (GET)
 * @param body what is sent there (POST): JSON when it starts with "{", else a form
 * @param type the kind of the body, when the service wants another one than JSON or a form
 * @param auth a header with the key, such as "authorization: abc123"
 * @param ok   words the answer of the service has when it took the text, as a regular expression; empty: any answer
 *             with a 2xx status
 */
@ConfigurationProperties("shop.sms")
record SmsSetup(@DefaultValue("") String url, @DefaultValue("") String body, @DefaultValue("") String type,
        @DefaultValue("") String auth, @DefaultValue("") String ok) {

    /** Whether a service is set up at all. */
    boolean set() {
        return !url.isBlank();
    }

    /** Nothing of it: the address and the header may hold the key. */
    @Override
    public String toString() {
        return set() ? "SmsSetup[set]" : "SmsSetup[not set]";
    }
}

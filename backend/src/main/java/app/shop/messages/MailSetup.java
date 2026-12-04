package app.shop.messages;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How emails leave this server: the SMTP server of the email service the owner signed up with. Only ever set on the
 * server (SHOP_MAIL_HOST and the others), never in the admin: the password is in it. See docs/texts-and-emails.md.
 *
 * @param from     the address the emails come from, of the shop's own domain, such as orders@amazoo.example; the
 *                 name of the shop goes with it
 * @param security "starttls" (port 587), "ssl" (port 465), or "none", only for a test server on the same computer
 */
@ConfigurationProperties("shop.mail")
record MailSetup(@DefaultValue("") String host, @DefaultValue("587") int port, @DefaultValue("") String user,
        @DefaultValue("") String password, @DefaultValue("") String from, @DefaultValue("starttls") String security) {

    /** Whether a service is set up at all. */
    boolean set() {
        return !host.isBlank();
    }

    @Override
    public String toString() {
        return "MailSetup[host=" + host + ", port=" + port + ", user=" + user + ", from=" + from + ", security="
                + security + "]";
    }
}

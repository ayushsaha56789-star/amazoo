package app.shop.messages;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import app.shop.messages.Sending.OutgoingMail;
import app.shop.messages.Sending.Trouble;

import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;

/**
 * An email on its way to the SMTP server of an email service: from the shop's own address with the shop's name, in
 * UTF-8, answered to customer care, and marked as sent by a machine. The server here is a made-up one on this computer
 * that takes one email.
 */
class SmtpMailTests {

    /** A mail server on this computer for one email; it refuses addresses with "refused" in them, and every password. */
    static final class Sink implements AutoCloseable {

        final ServerSocket socket;
        final CompletableFuture<String> data = new CompletableFuture<>();
        final List<String> commands = new CopyOnWriteArrayList<>();

        Sink() throws IOException {
            socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            Thread.ofVirtual().start(this::serve);
        }

        int port() {
            return socket.getLocalPort();
        }

        private void serve() {
            try (var client = socket.accept();
                    var in = new BufferedReader(new InputStreamReader(client.getInputStream(), UTF_8));
                    var out = client.getOutputStream()) {
                reply(out, "220 sink ESMTP");
                String line;
                while ((line = in.readLine()) != null) {
                    commands.add(line);
                    var command = line.toUpperCase(Locale.ROOT);
                    if (command.startsWith("EHLO")) {
                        reply(out, "250-sink\r\n250-AUTH PLAIN LOGIN\r\n250 8BITMIME");
                    } else if (command.startsWith("AUTH")) {
                        reply(out, "535 5.7.8 Authentication failed");
                    } else if (command.startsWith("RCPT TO") && command.contains("REFUSED")) {
                        reply(out, "550 5.1.1 No such mailbox");
                    } else if (command.equals("DATA")) {
                        reply(out, "354 Go on");
                        var message = new StringBuilder();
                        while ((line = in.readLine()) != null && !line.equals(".")) {
                            message.append(line.startsWith("..") ? line.substring(1) : line).append("\r\n");
                        }
                        data.complete(message.toString());
                        reply(out, "250 Queued");
                    } else if (command.equals("QUIT")) {
                        reply(out, "221 Bye");
                        break;
                    } else {
                        reply(out, "250 OK");
                    }
                }
            } catch (IOException e) {
                data.completeExceptionally(e);
            }
        }

        private static void reply(OutputStream out, String words) throws IOException {
            out.write((words + "\r\n").getBytes(UTF_8));
            out.flush();
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    private static MailSetup setup(int port) {
        return new MailSetup("127.0.0.1", port, "", "", "shop@example.com", "none");
    }

    private static OutgoingMail mail(String to) {
        return new OutgoingMail(to, "Back in stock: Café mug", "Please pay ₹1,299 in cash.\n\nThank you.", "Amazoo",
                "help@example.com");
    }

    @Test
    void anEmailComesFromTheShopWithItsNameAndAnswersGoToCustomerCare() throws Exception {
        try (var sink = new Sink()) {
            new SmtpMail(setup(sink.port())).send(mail("asha@example.com"));
            var message = new MimeMessage(Session.getInstance(new Properties()),
                    new ByteArrayInputStream(sink.data.get(10, TimeUnit.SECONDS).getBytes(UTF_8)));
            var from = (InternetAddress) message.getFrom()[0];
            assertThat(from.getAddress()).isEqualTo("shop@example.com");
            assertThat(from.getPersonal()).isEqualTo("Amazoo");
            assertThat(message.getRecipients(Message.RecipientType.TO)).extracting(Address::toString)
                    .containsExactly("asha@example.com");
            assertThat(message.getReplyTo()).extracting(Address::toString).containsExactly("help@example.com");
            assertThat(message.getSubject()).isEqualTo("Back in stock: Café mug");
            assertThat(message.getHeader("Auto-Submitted")).containsExactly("auto-generated");
            assertThat(message.getContentType()).startsWithIgnoringCase("text/plain").containsIgnoringCase("utf-8");
            // the last line ends as every line of an email does
            assertThat(((String) message.getContent()).replace("\r\n", "\n"))
                    .isEqualTo("Please pay ₹1,299 in cash.\n\nThank you.\n");
            assertThat(sink.commands).noneMatch(command -> command.toUpperCase(Locale.ROOT).startsWith("AUTH"));
        }
    }

    @Test
    void withoutAnAddressOfCustomerCareThereIsNoReplyTo() throws Exception {
        try (var sink = new Sink()) {
            new SmtpMail(setup(sink.port())).send(new OutgoingMail("asha@example.com", "Your order", "Words.", "Amazoo",
                    ""));
            var message = new MimeMessage(Session.getInstance(new Properties()),
                    new ByteArrayInputStream(sink.data.get(10, TimeUnit.SECONDS).getBytes(UTF_8)));
            assertThat(message.getHeader("Reply-To")).isNull();
        }
    }

    @Test
    void anAddressTheServiceRefusesIsGivenUp() throws Exception {
        try (var sink = new Sink()) {
            var smtp = new SmtpMail(setup(sink.port()));
            assertThatThrownBy(() -> smtp.send(mail("refused@example.com"))).isInstanceOfSatisfying(Trouble.class, t -> {
                assertThat(t).hasMessage("The email service refused the address it was to go to.");
                assertThat(t.last()).isTrue();
            });
        }
        assertThatThrownBy(() -> new SmtpMail(setup(1)).send(mail("not an address")))
                .isInstanceOfSatisfying(Trouble.class, t -> {
                    assertThat(t).hasMessage("The email address is not one an email can go to.");
                    assertThat(t.last()).isTrue();
                });
    }

    @Test
    void aServiceThatCannotBeReachedOrRefusesThePasswordIsTriedAgain() throws Exception {
        int closed;
        try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closed = socket.getLocalPort();
        }
        assertThatThrownBy(() -> new SmtpMail(setup(closed)).send(mail("asha@example.com")))
                .isInstanceOfSatisfying(Trouble.class, t -> {
                    assertThat(t).hasMessage("The email service could not be reached.");
                    assertThat(t.last()).isFalse();
                });
        try (var sink = new Sink()) {
            var smtp = new SmtpMail(new MailSetup("127.0.0.1", sink.port(), "shop@example.com", "made-up-password",
                    "shop@example.com", "none"));
            assertThatThrownBy(() -> smtp.send(mail("asha@example.com"))).isInstanceOfSatisfying(Trouble.class, t -> {
                assertThat(t).hasMessageStartingWith("The email service did not take the user name and password")
                        .hasMessageNotContaining("made-up-password");
                assertThat(t.last()).isFalse();
            });
        }
    }

    @Test
    void settingsThatAreNotRightAreToldWithoutThePassword() {
        assertThatThrownBy(() -> new SmtpMail(new MailSetup("smtp.example.com", 587, "u", "secret-1", "", "starttls")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("SHOP_MAIL_FROM is empty: the shop needs an address to send from.");
        assertThatThrownBy(() -> new SmtpMail(new MailSetup("smtp.example.com", 587, "u", "secret-2", "shop", "ssl")))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("SHOP_MAIL_FROM is not an email address.");
        assertThatThrownBy(() -> new SmtpMail(new MailSetup("smtp.example.com", 587, "u", "secret-3", "shop@example.com",
                "tls"))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("SHOP_MAIL_SECURITY is not starttls, ssl or none.");
        assertThat(new MailSetup("smtp.example.com", 587, "u", "secret-4", "shop@example.com", "ssl").toString())
                .doesNotContain("secret-4");
    }
}

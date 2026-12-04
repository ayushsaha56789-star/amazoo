package app.shop.messages;

import java.io.UnsupportedEncodingException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

import app.shop.messages.Sending.OutgoingMail;
import app.shop.messages.Sending.Trouble;

import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;

/**
 * Sends an email through the SMTP server of an email service, as {@link MailSetup} gives it: plain words, from the
 * shop's own address with the shop's name, answered to the email address of customer care when there is one. What the
 * service answers is never kept nor written in the log: it may repeat the email, and an email may hold a code.
 */
final class SmtpMail implements Sending.MailService {

    private final JavaMailSenderImpl sender;
    private final String from;

    /** Checks the settings: the words of a mistake never repeat the password. */
    SmtpMail(MailSetup setup) {
        if (setup.from().isBlank()) {
            throw new IllegalArgumentException("SHOP_MAIL_FROM is empty: the shop needs an address to send from.");
        }
        try {
            new InternetAddress(setup.from().strip(), true);
        } catch (AddressException e) {
            throw new IllegalArgumentException("SHOP_MAIL_FROM is not an email address.");
        }
        this.from = setup.from().strip();
        sender = new JavaMailSenderImpl();
        sender.setHost(setup.host().strip());
        sender.setPort(setup.port());
        sender.setDefaultEncoding("UTF-8");
        var properties = new Properties();
        if (!setup.user().isBlank()) {
            sender.setUsername(setup.user());
            sender.setPassword(setup.password());
            properties.put("mail.smtp.auth", "true");
        }
        switch (setup.security().strip().toLowerCase(Locale.ROOT)) {
            case "starttls" -> {
                properties.put("mail.smtp.starttls.enable", "true");
                properties.put("mail.smtp.starttls.required", "true");
            }
            case "ssl" -> {
                sender.setProtocol("smtps");
                properties.put("mail.smtps.auth", properties.getOrDefault("mail.smtp.auth", "false"));
            }
            case "none" -> {
                // only for a test server on the same computer
            }
            default -> throw new IllegalArgumentException("SHOP_MAIL_SECURITY is not starttls, ssl or none.");
        }
        for (var protocol : new String[] {"smtp", "smtps"}) {
            properties.put("mail." + protocol + ".connectiontimeout", "10000");
            properties.put("mail." + protocol + ".timeout", "15000");
            properties.put("mail." + protocol + ".writetimeout", "15000");
            properties.put("mail." + protocol + ".ssl.checkserveridentity", "true");
        }
        sender.setJavaMailProperties(properties);
    }

    @Override
    public void send(OutgoingMail mail) throws Trouble {
        try {
            var message = sender.createMimeMessage();
            var helper = new MimeMessageHelper(message, false, "UTF-8");
            helper.setFrom(new InternetAddress(from, mail.shop(), "UTF-8"));
            helper.setTo(new InternetAddress(mail.to(), true));
            if (!mail.replyTo().isBlank()) {
                helper.setReplyTo(mail.replyTo());
            }
            helper.setSubject(mail.subject());
            helper.setText(mail.body(), false);
            // an email that answers itself, such as an "away" answer, does not answer this one
            message.setHeader("Auto-Submitted", "auto-generated");
            sender.send(message);
        } catch (AddressException e) {
            throw new Trouble("The email address is not one an email can go to.", true);
        } catch (MessagingException | UnsupportedEncodingException e) {
            throw new Trouble("The email could not be made.");
        } catch (MailAuthenticationException e) {
            throw new Trouble("The email service did not take the user name and password of the server"
                    + " (SHOP_MAIL_USER, SHOP_MAIL_PASSWORD).");
        } catch (MailException e) {
            if (refused(e)) {
                throw new Trouble("The email service refused the address it was to go to.", true);
            }
            if (unreached(e)) {
                throw new Trouble("The email service could not be reached.");
            }
            throw new Trouble("The email service did not take the email.");
        }
    }

    /** Whether the service said no to the address itself: trying again does not help. */
    private static boolean refused(MailException e) {
        return causes(e).stream().anyMatch(cause -> cause instanceof SendFailedException failed
                && failed.getInvalidAddresses() != null && failed.getInvalidAddresses().length > 0);
    }

    private static boolean unreached(MailException e) {
        return causes(e).stream().anyMatch(cause -> cause instanceof ConnectException
                || cause instanceof UnknownHostException || cause instanceof SocketTimeoutException);
    }

    /** The mistake, what caused it, and the mistake of each email that was not taken, with their causes. */
    private static List<Throwable> causes(MailException e) {
        var all = new ArrayList<Throwable>();
        var start = new ArrayList<Throwable>(List.of(e));
        if (e instanceof MailSendException send) {
            start.addAll(List.of(send.getMessageExceptions()));
        }
        for (var first : start) {
            for (Throwable cause = first; cause != null && !all.contains(cause); cause = cause.getCause()) {
                all.add(cause);
            }
        }
        return all;
    }
}

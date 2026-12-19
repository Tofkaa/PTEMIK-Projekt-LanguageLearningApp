package com.languageapp.backend.mail;

import com.languageapp.backend.observability.OperationsMetrics;
import jakarta.mail.*;
import jakarta.mail.internet.MimeMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.*;
import org.springframework.mail.javamail.*;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * One bounded SMTP attempt, never sleep/retry here and never claim inbox delivery.
 */
@Service
public class SmtpMailTransport {
    public record Failure(String category, boolean retryable) {
    }

    private final JavaMailSender sender;
    private final OperationsMetrics metrics;
    private final String from;

    public SmtpMailTransport(JavaMailSender sender, OperationsMetrics metrics,
            @Value("${app.mail.from-address:}") String fromAddress,
            @Value("${spring.mail.username:noreply@languageapp.com}") String smtpUsername) {
        this.sender = sender;
        this.metrics = metrics;
        this.from = fromAddress.isBlank() ? smtpUsername : fromAddress.strip();
    }

    public void send(UUID id, MailPayload payload) throws MessagingException {
        var work = metrics.begin(OperationsMetrics.Operation.MAIL);
        boolean accepted = false;
        try {
            MimeMessage message = sender.createMimeMessage();
            var helper = new MimeMessageHelper(message, true, "UTF-8");
            try {
                helper.setFrom(from, "LanguageApp");
            } catch (java.io.UnsupportedEncodingException failure) {
                throw new MessagingException("Cannot encode sender name", failure);
            }
            helper.setTo(payload.recipient());
            helper.setSubject(payload.subject());
            helper.setText(payload.html(), true);
            message.setHeader("Message-ID", "<" + id + "@languageapp.local>");
            message.setHeader("X-LanguageApp-Delivery-ID", id.toString());
            sender.send(message);
            accepted = true;
        } finally {
            metrics.finish(work, accepted);
        }
    }

    public Failure classify(Throwable failure) {
        if (failure instanceof MailAuthenticationException) return new Failure("SMTP_AUTH_CONFIG", true);
        if (failure instanceof MailParseException || failure instanceof MessagingException)
            return new Failure("INVALID_CONTENT", false);
        // Mailtrap's 550 throttle is transient even though its status is 5xx. Inspect but never persist/log the
        // provider text.
        if (failure instanceof MailSendException send) {
            if (send.getMessage() != null &&
                    send.getMessage().toLowerCase(Locale.ROOT).contains("too many emails per second"))
                return new Failure("SMTP_THROTTLED", true);
            for (Exception nested : send.getMessageExceptions()) {
                Throwable current = nested;
                for (int depth = 0; current != null && depth < 8; depth++) {
                    if (current instanceof org.eclipse.angus.mail.smtp.SMTPAddressFailedException address &&
                            address.getReturnCode() >= 500) return new Failure("SMTP_REJECTED", false);
                    if (current instanceof org.eclipse.angus.mail.smtp.SMTPSendFailedException smtp &&
                            smtp.getReturnCode() >= 500) return new Failure("SMTP_REJECTED", false);
                    current = current.getCause();
                }
            }
        }
        return new Failure("SMTP_TEMPORARY", true);
    }
}

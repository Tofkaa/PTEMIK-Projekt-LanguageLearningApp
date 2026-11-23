package com.languageapp.backend.mail;

/**
 * Only encrypted at rest; usable secrets must never become diagnostic text.
 */
public record MailPayload(String recipient, String subject, String html, String validationSecret) {
    public MailPayload {
        if (recipient == null || subject == null || html == null || validationSecret == null ||
                recipient.length() > 254 || subject.length() > 160 || html.length() > 32768 ||
                validationSecret.length() > 4096)
            throw new IllegalArgumentException("Invalid mail envelope.");
    }

    @Override
    public String toString() {
        return "MailPayload[redacted]";
    }
}

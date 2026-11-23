package com.languageapp.backend.service;

import com.languageapp.backend.mail.*;
import com.languageapp.backend.repository.UserRepository;
import com.languageapp.backend.exception.BadRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.util.HtmlUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Renders and durably queues mail in the caller's transaction. Never performs SMTP or asynchronous scheduling.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class EmailService {
    private final MailOutboxQueue outbox;
    private final UserRepository users;
    @Value("${app.frontend.url:http://localhost:5173}")
    private String frontendUrl;

    private UUID owner(String email) {
        return users.findByEmail(email).orElseThrow(() -> new BadRequestException("A fiók nem érhető el.")).getUserId();
    }

    private String escape(String value) {
        return HtmlUtils.htmlEscape(value);
    }

    private String url(String path, String secret) {
        return escape(frontendUrl.replaceAll("/+$", "") + path + URLEncoder.encode(secret, StandardCharsets.UTF_8));
    }

    private void queue(UUID owner, MailKind kind, String recipient, String subject, String body, String secret) {
        String html = "<!doctype html><html lang=\"hu\"><head><meta charset=\"UTF-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"></head>"
                +
                "<body style=\"background-color:#FFFFFF;color:#212529;font-family:Arial,sans-serif;font-size:16px;" +
                "line-height:1.5;padding:16px;overflow-wrap:anywhere;\">" +
                body + "</body></html>";
        outbox.enqueue(owner, kind, new MailPayload(recipient, subject, html, secret));
    }

    public void sendVerificationEmail(String recipient, String name, String token) {
        queue(owner(recipient), MailKind.VERIFICATION, recipient, "Erősítsd meg az e-mail címedet",
                "<h1>Üdvözlünk a LanguageApp-ban, " + escape(name) + "!</h1>"
                        + "<p>Kérjük, kattints az alábbi linkre a fiókod megerősítéséhez. A link 24 óráig érvényes.</p>"
                        + "<a href='" + url("/verify?token=", token) +
                        "' style='display:inline-block;padding:10px 20px;background-color:#0056B3;color:#FFF;" +
                        "text-decoration:underline;border-radius:5px;'>Fiók Megerősítése</a>"
                        + "<p>Ha nem te regisztráltál, hagyd figyelmen kívül ezt az e-mailt.</p>", token);
    }

    public void sendPasswordResetEmail(String recipient, String token) {
        queue(owner(recipient), MailKind.PASSWORD_RESET, recipient, "Jelszó visszaállítás - LanguageApp",
                "<h1>Jelszó visszaállítása</h1><p>Kaptunk egy kérést a jelszavad visszaállítására. Kattints a linkre " +
                        "az új jelszó beállításához. A link 1 óráig érvényes.</p>"
                        + "<a href='" + url("/reset-password?token=", token) +
                        "' style='display:inline-block;padding:10px 20px;background-color:#DC3545;color:#FFF;" +
                        "text-decoration:underline;border-radius:5px;'>Jelszó Visszaállítása</a>"
                        +
                        "<p>Ha nem te kérted a visszaállítást, a jelszavad biztonságban van, és ezt az e-mailt " +
                        "figyelmen kívül hagyhatod.</p>",
                token);
    }

    public void sendAccountDeletionConfirmation(String recipient, String token) {
        queue(owner(recipient), MailKind.ACCOUNT_DELETION, recipient, "Fióktörlés jóváhagyása – LanguageApp",
                "<h1>Fióktörlés jóváhagyása</h1><p>Kérést kaptunk LanguageApp-fiókod végleges megszüntetésére. A link" +
                        " 15 percig érvényes.</p>"
                        +
                        "<p>A link megnyitása nem törli a fiókot. Először áttekintheted a következményeket, majd " +
                        "külön megerősítheted a törlést.</p>"
                        +
                        "<p>A kérést indító böngészőprofilban nyisd meg, és addig ne jelentkezz ki. Új belépés után " +
                        "új link szükséges.</p>"
                        + "<a href='" + url("/account-deletion#token=", token) +
                        "' style='display:inline-block;padding:10px 20px;background-color:#0056B3;color:#FFF;" +
                        "text-decoration:underline;border-radius:5px;'>Fióktörlés áttekintése</a>"
                        +
                        "<p>Ha nem te indítottad a kérést, ne hagyd jóvá. A levél figyelmen kívül hagyása nem törli a" +
                        " fiókodat.</p>",
                token);
    }

    public void sendEmailChangeOtp(UUID owner, String recipient, String code) {
        queue(owner, MailKind.EMAIL_CHANGE_OTP, recipient, "E-mail cím módosítás megerősítése - LanguageApp",
                "<h1>E-mail cím módosításának megerősítése</h1><p>Kaptunk egy kérést, hogy a LanguageApp fiókod " +
                        "e-mail címét erre a címre módosítsuk.</p>"
                        +
                        "<p>A módosítás véglegesítéséhez írd be az alábbi 6-jegyű ellenőrző kódot a Beállítások " +
                        "oldalon (a kód 15 percig érvényes):</p>"
                        +
                        "<div style='display:inline-block;padding:12px 24px;background-color:#17a2b8;color:#212529;" +
                        "font-size:24px;font-weight:bold;letter-spacing:4px;border-radius:5px;margin:10px 0;'>" +
                        escape(code) + "</div>"
                        + "<p>Ha nem te kezdeményezted a módosítást, hagyd figyelmen kívül ezt az üzenetet.</p>", code);
    }

    public void sendEmailChangeSecurityAlert(String recipient, String newEmail) {
        queue(owner(recipient), MailKind.EMAIL_CHANGE_NOTICE, recipient,
                "Biztonsági értesítés: E-mail módosítási kérelem - LanguageApp",
                "<h1>Biztonsági értesítés: E-mail cím módosítás</h1><p>Értesítünk, hogy a LanguageApp fiókodhoz " +
                        "e-mail cím módosítást kezdeményeztek a következő új címre: <strong>" +
                        escape(newEmail) + "</strong></p>"
                        + "<p>A folyamat befejezéséhez az új e-mail címre küldött 6-jegyű kód megadása szükséges.</p>"
                        +
                        "<p style='color:#DC3545;font-weight:bold;'>Ha NEM te kezdeményezted ezt a módosítást, valaki" +
                        " hozzáférhetett a jelszavadhoz! Kérjük, azonnal lépj be és változtasd meg a jelszavadat a " +
                        "Beállítások menüben.</p>",
                newEmail);
    }

    public void sendOAuthLinkCode(String recipient, String provider, String code) {
        queue(owner(recipient), MailKind.OAUTH_LINK_OTP, recipient, "Belépési mód összekapcsolása – LanguageApp",
                "<h1>" + escape(provider) +
                        "-belépés hozzáadása</h1><p>A meglévő LanguageApp-fiókod megerősítéséhez írd be ezt az " +
                        "egyszeri kódot a Beállítások oldalon:</p>"
                        + "<p style='font-size:24px;font-weight:bold;letter-spacing:4px'>" + escape(code) +
                        "</p><p>A kód 15 percig, legfeljebb öt hibás próbálkozásig érvényes. Maradj a kérést indító " +
                        "bejelentkezésben.</p>"
                        +
                        "<p>Ez még nem kapcsol össze fiókokat: a szolgáltatói hitelesítés után külön jóváhagyás " +
                        "szükséges. Ha nem te kérted, ne add meg a kódot.</p>",
                code);
    }

    public void sendOAuthLinkSecurityAlert(String recipient, String provider) {
        queue(owner(recipient), MailKind.OAUTH_LINK_NOTICE, recipient, "Új belépési mód hozzáadva – LanguageApp",
                "<h1>Új belépési mód</h1><p>A fiókodhoz sikeresen hozzákapcsoltál egy " + escape(provider) +
                        "-fiókot.</p>"
                        +
                        "<p>Az eredeti e-mail-címed, jelszavad és tanulási adataid változatlanok.</p><p>Ha nem te " +
                        "végezted a módosítást, ellenőrizd a fiókod biztonságát.</p>",
                "");
    }

    public void sendTotpSecurityAlert(String recipient, String action) {
        queue(owner(recipient), MailKind.TOTP_NOTICE, recipient, "Kétfaktoros hitelesítés – LanguageApp",
                "<h1>Biztonsági értesítés</h1><p>A fiókod kétfaktoros beállításait módosították: "
                        + escape(action) +
                        ".</p><p>Ha nem te kezdeményezted, lépj kapcsolatba az adminisztrátorral.</p>",
                UUID.randomUUID().toString());
    }
}

package com.languageapp.backend.mail;

import com.languageapp.backend.observability.OperationsMetrics;
import jakarta.mail.*;
import jakarta.mail.internet.MimeMessage;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.junit.jupiter.api.*;
import org.springframework.mail.*;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SmtpMailTransportTest {
    final JavaMailSender sender = mock(JavaMailSender.class);
    final SmtpMailTransport transport = new SmtpMailTransport(sender, mock(OperationsMetrics.class),
            "sender@example.test", "service-login");

    @BeforeEach
    void setup() {
        when(sender.createMimeMessage()).thenAnswer(call -> new MimeMessage(Session.getInstance(new Properties())));
    }

    @Test
    void performsOnlyOneAttemptAndKeepsTheSameMessageIdAcrossRecovery() throws Exception {
        UUID id = UUID.randomUUID();
        var payload = new MailPayload("to@example.test", "Teszt", "<html lang=\"hu\"><body>123456</body></html>",
                "secret");
        transport.send(id, payload);
        transport.send(id, payload);
        var captured = org.mockito.ArgumentCaptor.forClass(MimeMessage.class);
        verify(sender, times(2)).send(captured.capture());
        assertEquals(captured.getAllValues().get(0).getMessageID(), captured.getAllValues().get(1).getMessageID());
        assertEquals(id.toString(), captured.getValue().getHeader("X-LanguageApp-Delivery-ID", null));
        assertEquals("LanguageApp <sender@example.test>", captured.getValue().getFrom()[0].toString());
    }

    @Test
    void keepsTheExistingSenderWhenTheNewSettingIsBlank() throws Exception {
        var legacy = new SmtpMailTransport(sender, mock(OperationsMetrics.class), "", "old@example.test");
        legacy.send(UUID.randomUUID(), new MailPayload("to@example.test", "test", "html", "secret"));
        var message = org.mockito.ArgumentCaptor.forClass(MimeMessage.class);
        verify(sender).send(message.capture());
        assertEquals("LanguageApp <old@example.test>", message.getValue().getFrom()[0].toString());
    }

    @Test
    void productionTransportRejectsAnSmtpServerWithoutStartTls() throws Exception {
        var configuration = new Properties();
        var source = SmtpMailTransport.class.getProtectionDomain().getCodeSource().getLocation().toURI();
        try (var input = source.resolve("application.properties").toURL().openStream()) {
            configuration.load(input);
        }
        var mailProperties = new Properties();
        var prefix = "spring.mail.properties.";
        configuration.stringPropertyNames().stream().filter(key -> key.startsWith(prefix))
                .forEach(key -> mailProperties.setProperty(key.substring(prefix.length()), configuration.getProperty(key)));
        assertEquals("true", mailProperties.getProperty("mail.smtp.ssl.checkserveridentity"));

        try (var smtp = new FakeSmtpServer()) {
            var real = new JavaMailSenderImpl();
            real.setHost("127.0.0.1");
            real.setPort(smtp.port());
            real.setUsername("service-login");
            real.setPassword("fixture-password");
            real.setJavaMailProperties(mailProperties);
            var production = new SmtpMailTransport(real, mock(OperationsMetrics.class), "sender@example.test",
                    real.getUsername());
            var failure = assertThrows(MailSendException.class, () -> production.send(UUID.randomUUID(),
                    new MailPayload("to@example.test", "test", "html", "secret")));
            assertTrue(failure.getMessage().contains("STARTTLS"));
            assertTrue(smtp.attempts.isEmpty());
            assertTrue(production.classify(failure).retryable());
        }
    }

    @Test
    void classifiesThrottleWithoutSleepingOrStoringProviderDetails() throws Exception {
        var failure = new MailSendException("550 Too many emails per second PRIVATE_RECIPIENT");
        assertEquals("SMTP_THROTTLED", transport.classify(failure).category());
        assertTrue(transport.classify(failure).retryable());
        assertFalse(transport.classify(failure).toString().contains("PRIVATE"));
        doThrow(failure).when(sender).send(any(MimeMessage.class));
        assertThrows(MailSendException.class,
                () -> transport.send(UUID.randomUUID(), new MailPayload("to@example.test", "test", "html", "secret")));
        verify(sender).send(any(MimeMessage.class));
    }

    @Test
    void treatsRecipientRejectionAsPermanentButAuthenticationAndNetworkAsRecoverable() {
        var rejected = mock(SMTPAddressFailedException.class);
        when(rejected.getReturnCode()).thenReturn(550);
        var send = new MailSendException(Map.of("test-message", rejected));
        assertFalse(transport.classify(send).retryable());
        assertEquals("SMTP_REJECTED", transport.classify(send).category());
        assertTrue(transport.classify(new MailAuthenticationException("PRIVATE_PASSWORD")).retryable());
        assertTrue(transport.classify(new MailSendException("temporary network")).retryable());
        assertFalse(transport.classify(new MessagingException("invalid MIME")).retryable());
    }
}

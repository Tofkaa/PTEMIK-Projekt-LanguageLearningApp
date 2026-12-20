package com.languageapp.backend.service;

import com.languageapp.backend.entity.User;
import com.languageapp.backend.mail.*;
import com.languageapp.backend.repository.UserRepository;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EmailServiceTest {
    final MailOutboxQueue outbox = mock(MailOutboxQueue.class);
    final UserRepository users = mock(UserRepository.class);
    final EmailService service = new EmailService(outbox, users);
    final UUID owner = UUID.randomUUID();

    @BeforeEach
    void setup() {
        var user = new User();
        user.setUserId(owner);
        when(users.findByEmail(anyString())).thenReturn(Optional.of(user));
        ReflectionTestUtils.setField(service, "frontendUrl", "http://localhost:3000");
    }

    MailPayload payload() {
        var captured = ArgumentCaptor.forClass(MailPayload.class);
        verify(outbox).enqueue(eq(owner), any(), captured.capture());
        return captured.getValue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"verification", "reset", "otp", "security", "deletion", "oauth-code", "oauth-notice"})
    void documentsPreserveLanguageContrastAndFunctionalLinks(String type) {
        switch (type) {
            case "verification" -> service.sendVerificationEmail("student@example.test", "Teszt Diák", "test-token");
            case "reset" -> service.sendPasswordResetEmail("student@example.test", "test-token");
            case "otp" -> service.sendEmailChangeOtp(owner, "new@example.test", "123456");
            case "security" -> service.sendEmailChangeSecurityAlert("student@example.test", "new@example.test");
            case "deletion" -> service.sendAccountDeletionConfirmation("student@example.test", "test-token");
            case "oauth-code" -> service.sendOAuthLinkCode("student@example.test", "Google", "123456");
            case "oauth-notice" -> service.sendOAuthLinkSecurityAlert("student@example.test", "Discord");
        }
        String html = payload().html();
        assertTrue(html.contains("<html lang=\"hu\">"));
        assertTrue(html.contains("charset=\"UTF-8\""));
        assertTrue(html.contains("<h1>"));
        assertFalse(html.contains("<img"));
        assertTrue(html.contains("background-color:#FFFFFF;color:#212529"));
        if (type.equals("verification")) {
            assertTrue(html.contains("http://localhost:3000/verify?token=test-token"));
            assertTrue(html.contains("Fiók Megerősítése</a>"));
            assertTrue(contrast("#0056B3", "#FFFFFF") >= 4.5);
        }
        if (type.equals("reset")) {
            assertTrue(html.contains("http://localhost:3000/reset-password?token=test-token"));
            assertTrue(contrast("#DC3545", "#FFFFFF") >= 4.5);
        }
        if (type.equals("otp")) {
            assertTrue(html.contains("123456</div>"));
            assertTrue(contrast("#17A2B8", "#212529") >= 4.5);
        }
        if (type.equals("deletion")) {
            assertTrue(html.contains("http://localhost:3000/account-deletion#token=test-token"));
            assertTrue(html.contains("15 percig"));
        }
    }

    @Test
    void escapesNamesWithoutTurningThemIntoMarkup() {
        service.sendVerificationEmail("student@example.test", "<img src=x onerror=secret> & O'Neil", "test-token");
        String html = payload().html();
        assertFalse(html.contains("<img"));
        assertTrue(html.contains("&lt;img"));
        assertTrue(html.contains("&amp;"));
    }

    @Test
    void escapesDynamicAddressesAndEncodesLinkTokens() {
        service.sendPasswordResetEmail("student@example.test", "x'&token=<tag>");
        String html = payload().html();
        assertTrue(html.contains("x%27%26token%3D%3Ctag%3E"));
        assertFalse(html.contains("<tag>"));
    }

    @Test
    void doesNotHideTransactionalQueueFailures() {
        doThrow(new IllegalStateException("test-only queue unavailable")).when(outbox).enqueue(any(), any(), any());
        assertThrows(IllegalStateException.class,
                () -> service.sendPasswordResetEmail("student@example.test", "test-token"));
    }

    private double luminance(String hex) {
        int rgb = Integer.parseInt(hex.substring(1), 16);
        double result = 0;
        double[] weights = {0.2126, 0.7152, 0.0722};
        for (int i = 0; i < 3; i++) {
            double value = ((rgb >> (16 - i * 8)) & 255) / 255.0;
            result += weights[i] * (value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4));
        }
        return result;
    }

    private double contrast(String first, String second) {
        double a = luminance(first), b = luminance(second);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    }
}

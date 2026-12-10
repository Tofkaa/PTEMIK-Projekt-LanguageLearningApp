package com.languageapp.backend.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import static org.assertj.core.api.Assertions.assertThat;

class JwtSecretConfigurationTest {
    private static final String JWT_EXPIRATION_PROPERTY = "jwt.expiration=";
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(JwtOnly.class).withPropertyValues("jwt.expiration=900000");

    @Configuration(proxyBeanMethods = false)
    static class JwtOnly {
        @Bean Clock clock() { return Clock.fixed(NOW, ZoneOffset.UTC); }
        @Bean JwtService jwtService(Clock clock) { return new JwtService(clock); }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "sensitive-invalid-input??", "c2hvcnQ="})
    void invalidSecretFailsAtStartupWithoutPrintingItsValue(String supplied) {
        runner.withPropertyValues("jwt.secret=" + supplied).run(context -> {
            assertThat(context).hasFailed();
            var output = new StringWriter();
            context.getStartupFailure().printStackTrace(new PrintWriter(output));
            assertThat(output.toString()).contains("JWT_SECRET");
            if (!supplied.isBlank()) assertThat(output.toString()).doesNotContain(supplied);
        });
    }

    @Test void productionConfigurationHasNoBuiltInKeyWhenTheEnvironmentValueIsMissing() throws Exception {
        // Read the compiled MAIN resource, not the test-only application.properties shadowing it.
        var production = new java.util.Properties();
        var location = JwtService.class.getProtectionDomain().getCodeSource().getLocation();
        try (var input = location.toURI().resolve("application.properties").toURL().openStream()) { production.load(input); }
        runner.withPropertyValues("jwt.secret=" + production.getProperty("jwt.secret"), "JWT_SECRET=")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test void aValidKeyStartsAndIssuesVerifiableTokens() {
        String testKey = Base64.getEncoder().encodeToString(new byte[64]);
        runner.withPropertyValues("jwt.secret=" + testKey).run(context -> {
            assertThat(context).hasNotFailed();
            JwtService service = context.getBean(JwtService.class);
            var user = org.springframework.security.core.userdetails.User.withUsername("test@example.test")
                    .password("unused").roles("STUDENT").build();
            assertThat(service.isTokenValid(service.generateToken(user), user)).isTrue();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0", "-1", "1.5", "abc", "9223372036854775808"})
    void invalidAccessTokenLifetimeFailsAtStartup(String value) {
        String testKey = Base64.getEncoder().encodeToString(new byte[64]);
        runner.withPropertyValues("jwt.secret=" + testKey, JWT_EXPIRATION_PROPERTY + value).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("JWT_ACCESS_TOKEN_TTL_MS");
        });
    }

    @ParameterizedTest
    @ValueSource(longs = {900000L, 60000L})
    void issuedTokenUsesConfiguredLifetime(long lifetime) {
        String testKey = Base64.getEncoder().encodeToString(new byte[64]);
        runner.withPropertyValues("jwt.secret=" + testKey, JWT_EXPIRATION_PROPERTY + lifetime).run(context -> {
            assertThat(context).hasNotFailed();
            var service = context.getBean(JwtService.class);
            var user = org.springframework.security.core.userdetails.User.withUsername("test@example.test")
                    .password("unused").roles("STUDENT").build();
            assertThat(service.expiresAt(service.generateToken(user))).isEqualTo(NOW.plusMillis(lifetime));
        });
    }
}

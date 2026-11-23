package com.languageapp.backend.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.client.registration.*;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OAuthLinkAuthorizationTest {
    ClientRegistration registration(String id) {
        return ClientRegistration.withRegistrationId(id).clientId("fixture-client").clientSecret("fixture-secret")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}").scope("email")
                .authorizationUri("https://provider.example/authorize").tokenUri("https://provider.example/token")
                .userInfoUri("https://provider.example/user").userNameAttributeName("id").build();
    }

    OAuthLinkAuthorization resolver(String origin) {
        return new OAuthLinkAuthorization(
                new InMemoryClientRegistrationRepository(registration("google"), registration("discord")),
                mock(OAuthLinkService.class), origin);
    }

    @Test
    void bothProvidersUseConfiguredHttpsCallbackEvenBehindHttpProxy() {
        var resolver = resolver("https://school.example:8443");
        for (String provider : new String[]{"google", "discord"}) {
            var request = new MockHttpServletRequest("GET", "/oauth2/authorization/" + provider);
            request.setServletPath(request.getRequestURI());
            request.setScheme("http");
            request.setServerName("spoofed.example");
            request.setServerPort(8080);
            request.addHeader("Forwarded", "proto=http;host=other.example");
            var authorization = resolver.resolve(request);
            assertNotNull(authorization);
            String expected = "https://school.example:8443/login/oauth2/code/" + provider;
            assertEquals(expected, authorization.getRedirectUri());
            String encoded = UriComponentsBuilder.fromUri(URI.create(authorization.getAuthorizationRequestUri()))
                    .build().getQueryParams().getFirst("redirect_uri");
            assertEquals(expected, URLDecoder.decode(encoded, StandardCharsets.UTF_8));
            assertNotNull(authorization.getState());
        }
    }

    @Test
    void explicitLoopbackDevelopmentOriginKeepsItsRegisteredPort() {
        var request = new MockHttpServletRequest("GET", "/oauth2/authorization/google");
        request.setServletPath(request.getRequestURI());
        assertEquals("http://localhost:8080/login/oauth2/code/google",
                resolver("http://localhost:8080").resolve(request).getRedirectUri());
    }

    @Test
    void unrelatedFrontendRoutesAreNotResolvedAsOAuthRequests() {
        assertNull(resolver("https://localhost").resolve(new MockHttpServletRequest("GET", "/oauth2/redirect")));
    }
}

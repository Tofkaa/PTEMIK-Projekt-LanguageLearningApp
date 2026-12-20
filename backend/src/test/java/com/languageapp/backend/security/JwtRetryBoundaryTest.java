package com.languageapp.backend.security;

import com.languageapp.backend.observability.ApiErrors;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.*;

import java.io.IOException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JwtRetryBoundaryTest {
    final JwtService jwt = mock(JwtService.class);
    final UserDetailsService users = mock(UserDetailsService.class);
    final RefreshTokenService sessions = mock(RefreshTokenService.class);
    final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwt, users, sessions);
    final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/change");
    final MockHttpServletResponse response = new MockHttpServletResponse();
    final FilterChain downstream = mock(FilterChain.class);
    final UUID sid = UUID.randomUUID();
    final UserDetails user = User.withUsername("fixture@example.test").password("test-only").roles("STUDENT").build();

    @BeforeEach
    void setup() {
        SecurityContextHolder.clearContext();
        request.addHeader("Authorization", "Bearer synthetic-test-token");
        when(jwt.extractUsername("synthetic-test-token")).thenReturn(user.getUsername());
        when(jwt.extractSessionId("synthetic-test-token")).thenReturn(sid);
        when(users.loadUserByUsername(user.getUsername())).thenReturn(user);
        when(jwt.isTokenValid("synthetic-test-token", user)).thenReturn(true);
        when(sessions.isSessionActive(sid, user.getUsername())).thenReturn(true);
    }

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @ValueSource(strings = {"expired", "missing-user", "disabled", "invalid", "revoked", "missing-subject"})
    void rejectedCredentialsCertifyThatDownstreamWorkNeverStarted(String kind) throws Exception {
        switch (kind) {
            case "expired" ->
                    when(jwt.extractUsername(anyString())).thenThrow(new JwtException("PRIVATE_TOKEN_DETAIL"));
            case "missing-user" -> when(users.loadUserByUsername(anyString())).thenThrow(
                    new UsernameNotFoundException("PRIVATE_ACCOUNT_DETAIL"));
            case "disabled" -> when(users.loadUserByUsername(anyString())).thenReturn(
                    User.withUsername(user.getUsername()).password("test").roles("STUDENT").disabled(true).build());
            case "invalid" -> when(jwt.isTokenValid(anyString(), any())).thenReturn(false);
            case "revoked" -> when(sessions.isSessionActive(sid, user.getUsername())).thenReturn(false);
            case "missing-subject" -> when(jwt.extractUsername(anyString())).thenReturn(null);
        }
        filter.doFilter(request, response, downstream);
        assertEquals(401, response.getStatus());
        assertEquals(ApiErrors.BEFORE_HANDLER, response.getHeader(ApiErrors.AUTH_REJECTION_HEADER));
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertFalse(response.getContentAsString().contains("PRIVATE"));
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verifyNoInteractions(downstream);
    }

    @Test
    void transientAuthenticationStorageFailureIs503WithoutReplayPermission() throws Exception {
        when(users.loadUserByUsername(anyString())).thenThrow(
                new DataAccessResourceFailureException("PRIVATE_SQL_VALUE"));
        filter.doFilter(request, response, downstream);
        assertEquals(503, response.getStatus());
        assertEquals("1", response.getHeader("Retry-After"));
        assertNull(response.getHeader(ApiErrors.AUTH_REJECTION_HEADER));
        assertFalse(response.getContentAsString().contains("PRIVATE"));
        verifyNoInteractions(downstream);
    }

    @Test
    void business401NeverReceivesReplayPermissionEvenIfAClientForwardsTheMarker() throws Exception {
        request.addHeader(ApiErrors.AUTH_REJECTION_HEADER, ApiErrors.BEFORE_HANDLER);
        filter.doFilter(request, response, (req, res) -> {
            assertNotNull(SecurityContextHolder.getContext().getAuthentication());
            ((jakarta.servlet.http.HttpServletResponse) res).setStatus(401);
        });
        assertEquals(401, response.getStatus());
        assertNull(response.getHeader(ApiErrors.AUTH_REJECTION_HEADER));
    }

    @Test
    void downstreamExceptionCannotBeReclassifiedAsAnEarlyAuthRejection() {
        assertThrows(IOException.class, () -> filter.doFilter(request, response, (req, res) -> {
            throw new IOException("Downstream write already ran");
        }));
        assertNull(response.getHeader(ApiErrors.AUTH_REJECTION_HEADER));
    }
}

package com.languageapp.backend.security;

import io.jsonwebtoken.JwtException;
import com.languageapp.backend.observability.ApiErrors;
import com.languageapp.backend.observability.SafeDiagnostics;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import jakarta.annotation.Nonnull;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserDetailsService userDetailsService;
    private final RefreshTokenService refreshTokenService;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/api/auth/");
    }

    @Override
    protected void doFilterInternal(
            @Nonnull HttpServletRequest request,
            @Nonnull HttpServletResponse response,
            @Nonnull FilterChain filterChain
    ) throws ServletException, IOException {

        String authHeader = request.getHeader("Authorization");

        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        final String jwt = authHeader.substring(7);

        if (jwt.isBlank() || "null".equals(jwt) || "undefined".equals(jwt)) {
            log.warn("Invalid literal string passed as JWT token.");
            filterChain.doFilter(request, response);
            return;
        }

        try {
            final String userEmail = jwtService.extractUsername(jwt);

            if (SecurityContextHolder.getContext().getAuthentication() == null) {
                if (userEmail == null) {
                    ApiErrors.rejectBeforeHandler(request, response, "Invalid or expired JWT token.");
                    return;
                }
                UserDetails userDetails = this.userDetailsService.loadUserByUsername(userEmail);
                if (!userDetails.isEnabled() || !jwtService.isTokenValid(jwt, userDetails)
                        || !refreshTokenService.isSessionActive(jwtService.extractSessionId(jwt), userEmail)) {
                    ApiErrors.rejectBeforeHandler(request, response, "Invalid or expired JWT token.");
                    return;
                }
                UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                        userDetails, null, userDetails.getAuthorities());
                authToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                var context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(authToken);
                SecurityContextHolder.setContext(context);
                // Retain authentication for this request's async SSE completion only, never in an HTTP session.
                new org.springframework.security.web.context.RequestAttributeSecurityContextRepository()
                        .saveContext(context, request, response);
            }
        } catch (JwtException | UsernameNotFoundException rejected) {
            log.warn("JWT authentication rejected.");
            SecurityContextHolder.clearContext();
            ApiErrors.rejectBeforeHandler(request, response, "Invalid or expired JWT token.");
            return;
        } catch (Exception failure) {
            SafeDiagnostics.failure(log, "auth.lookup.unavailable", failure);
            SecurityContextHolder.clearContext();
            response.setHeader("Retry-After", "1");
            ApiErrors.write(request, response, 503, "Authentication is temporarily unavailable.");
            return;
        }
        // Keep downstream work outside the authentication catch: a handler failure is never replay-safe.

        filterChain.doFilter(request, response);
    }
}

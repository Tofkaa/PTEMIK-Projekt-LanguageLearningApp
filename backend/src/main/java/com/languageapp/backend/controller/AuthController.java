package com.languageapp.backend.controller;

import com.languageapp.backend.dto.request.LoginRequest;
import com.languageapp.backend.dto.request.RegisterRequest;
import com.languageapp.backend.dto.request.ResetPasswordRequest;
import com.languageapp.backend.dto.response.AuthResponse;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.security.AuthenticationService;
import com.languageapp.backend.security.TotpService;
import com.languageapp.backend.service.AuditTrail;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AccountStatusException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.annotation.*;

/**
 * REST controller responsible for authentication-related operations.
 */
@Slf4j
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthenticationService authenticationService;
    private final com.languageapp.backend.security.ApiRequestLimiter requestLimits;
    private final AuditTrail auditTrail;

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
        requestLimits.anonymousAccount(com.languageapp.backend.security.RequestOperation.REGISTER, request.getEmail());
        AuthenticationService.AuthResult result = authenticationService.register(request);

        ResponseCookie cookie = createCookie(result.refreshToken(), false);

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(result.responseDto());
    }

    /**
     * Endpoint to verify email based on token
     */
    @GetMapping("/verify")
    public ResponseEntity<String> verifyEmail(@RequestParam String token) {
        log.info("Received email verification request for token");
        authenticationService.verifyEmail(token);
        return ResponseEntity.ok("E-mail cím sikeresen megerősítve!");
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request,
            @CookieValue(name = TotpService.DEVICE_COOKIE, required = false) String deviceToken) {
        requestLimits.anonymousAccount(com.languageapp.backend.security.RequestOperation.LOGIN, request.getEmail());
        AuthenticationService.AuthResult result;
        try {
            result = authenticationService.authenticate(request, deviceToken);
        } catch (BadCredentialsException | AccountStatusException rejected) {
            auditTrail.securityOutcome(null, "LOGIN_PASSWORD", null, false);
            throw rejected;
        }

        if (result.responseDto().getTotpChallenge() != null) {
            return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .header(HttpHeaders.SET_COOKIE, createCookie("", 0).toString())
                    .body(result.responseDto());
        }
        ResponseCookie cookie = createCookie(result.refreshToken(), request.isRememberMe());

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(result.responseDto());
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(
            @CookieValue(name = "refreshToken", required = false) String refreshToken) {

        if (refreshToken == null || refreshToken.trim().isEmpty()) {
            log.warn("Token refresh failed: Missing refreshToken cookie.");
            throw new BadRequestException("Missing refresh token, please login again.");
        }

        AuthResponse response = authenticationService.refreshToken(refreshToken);
        return ResponseEntity.ok(response);
    }

    public record SecondFactor(String challenge, String code, boolean rememberDevice) {
        @Override
        public String toString() {
            return "SecondFactor[redacted]";
        }
    }

    @PostMapping(value = "/totp", consumes = org.springframework.http.MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<AuthResponse> completeTotp(@RequestBody SecondFactor request,
            @RequestHeader(name = HttpHeaders.USER_AGENT, required = false) String userAgent,
            @CookieValue(name = TotpService.DEVICE_COOKIE, required = false) String deviceToken) {
        var login = authenticationService.completeTotp(request.challenge(), request.code(),
                request.rememberDevice(), deviceToken, userAgent);
        if (login == null) {
            auditTrail.securityOutcome(null, "LOGIN_TOTP", null, false);
            throw TotpService.invalidCode();
        }
        var response = ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.SET_COOKIE,
                        createCookie(login.result().refreshToken(), login.rememberSession()).toString());
        if (login.deviceToken() != null)
            response.header(HttpHeaders.SET_COOKIE,
                    deviceCookie(login.deviceToken(), TotpService.DEVICE_LIFETIME.toSeconds()).toString());
        return response.body(login.result().responseDto());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @CookieValue(name = "refreshToken", required = false) String refreshToken,
            @CookieValue(name = TotpService.DEVICE_COOKIE, required = false) String deviceToken) {
        authenticationService.logout(refreshToken, deviceToken);

        ResponseCookie deadCookie = ResponseCookie.from("refreshToken", "")
                .httpOnly(true)
                .secure(true)
                .path("/")
                .maxAge(0)
                .sameSite("Lax")
                .build();

        log.info("auth.logout.completed");

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, deadCookie.toString(), deviceCookie("", 0).toString())
                .build();
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<String> forgotPassword(@RequestParam String email) {
        log.info("Received forgot password request");
        requestLimits.anonymousAccount(com.languageapp.backend.security.RequestOperation.RESET_REQUEST, email);
        authenticationService.requestPasswordReset(email);
        // Always return this response, to not leak if the user with said email exists or not
        return ResponseEntity.ok("Ha létezik fiók ezzel az e-mail címmel, elküldtük a visszaállító linket.");
    }

    @PostMapping("/reset-password")
    public ResponseEntity<String> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        log.info("Received password reset confirmation request");
        requestLimits.anonymousAccount(com.languageapp.backend.security.RequestOperation.RESET_REDEEM,
                request.getToken());
        authenticationService.resetPassword(request.getToken(), request.getNewPassword());
        return ResponseEntity.ok("Jelszó sikeresen frissítve!");
    }

    static ResponseCookie createCookie(String refreshToken, boolean rememberMe) {
        return createCookie(refreshToken, rememberMe ? (7 * 24 * 60 * 60) : -1);
    }

    private static ResponseCookie createCookie(String refreshToken, long maxAgeInSeconds) {
        return ResponseCookie.from("refreshToken", refreshToken)
                .httpOnly(true)
                .secure(true)
                .path("/")
                .maxAge(maxAgeInSeconds)
                .sameSite("Lax")
                .build();
    }

    static ResponseCookie deviceCookie(String token, long maxAge) {
        return ResponseCookie.from(TotpService.DEVICE_COOKIE, token).httpOnly(true)
                .secure(true).path("/").maxAge(maxAge).sameSite("Strict").build();
    }
}

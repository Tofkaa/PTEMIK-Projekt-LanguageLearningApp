package com.languageapp.backend.controller;

import com.languageapp.backend.security.JwtService;
import com.languageapp.backend.security.TotpService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class TotpController {
    private final TotpService totp;
    private final JwtService jwt;

    public record EnrollmentRequest(String password, String code) {
        @Override public String toString() { return "EnrollmentRequest[redacted]"; }
    }
    public record Credentials(String password, String code, boolean rememberSession) {
        @Override public String toString() { return "Credentials[redacted]"; }
    }
    public record Recovery(String password, String code, boolean identityVerified, String reason) {
        @Override public String toString() { return "Recovery[redacted]"; }
    }
    public record Changed(List<String> codes, String accessToken) {
        @Override public String toString() { return "Changed[redacted]"; }
    }

    @ModelAttribute
    public void preventCaching(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Referrer-Policy", "no-referrer");
    }

    @GetMapping("/api/users/me/totp")
    public TotpService.Status status(Authentication auth) {
        return totp.status(auth.getName());
    }

    @PostMapping("/api/users/me/totp/enrollment")
    public TotpService.Enrollment enrollment(Authentication auth, @RequestHeader("Authorization") String access,
                                             @CookieValue(name = "refreshToken", required = false) String cookie,
                                             @RequestBody EnrollmentRequest request) {
        return totp.start(auth.getName(), session(access), cookie, request.password(), request.code());
    }

    @PostMapping("/api/users/me/totp/enable")
    public ResponseEntity<Changed> enable(Authentication auth, @RequestHeader("Authorization") String access,
                                @CookieValue(name = "refreshToken", required = false) String cookie,
                                @RequestBody Credentials request) {
        return changed(totp.enable(auth.getName(), session(access), cookie, request.code()), request.rememberSession());
    }

    @DeleteMapping("/api/users/me/totp/enrollment")
    public void cancelEnrollment(Authentication auth, @RequestHeader("Authorization") String access,
                                 @CookieValue(name = "refreshToken", required = false) String cookie) {
        totp.cancelEnrollment(auth.getName(), session(access), cookie);
    }

    @PostMapping("/api/users/me/totp/recovery-codes")
    public ResponseEntity<Changed> regenerate(Authentication auth, @RequestHeader("Authorization") String access,
                                    @CookieValue(name = "refreshToken", required = false) String cookie,
                                    @RequestBody Credentials request) {
        return changed(totp.regenerate(auth.getName(), session(access), cookie, request.password(), request.code()),
                request.rememberSession());
    }

    @PostMapping("/api/users/me/totp/disable")
    public ResponseEntity<Changed> disable(Authentication auth, @RequestHeader("Authorization") String access,
                        @CookieValue(name = "refreshToken", required = false) String cookie,
                        @RequestBody Credentials request) {
        return changed(totp.disable(auth.getName(), session(access), cookie, request.password(), request.code()),
                request.rememberSession());
    }

    @DeleteMapping("/api/users/me/totp/devices/{id}")
    public void revoke(Authentication auth, @RequestHeader("Authorization") String access,
                       @CookieValue(name = "refreshToken", required = false) String cookie, @PathVariable UUID id) {
        totp.revokeDevice(auth.getName(), session(access), cookie, id);
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/api/admin/users/{id}/totp-recovery")
    public void recover(Authentication auth, @RequestHeader("Authorization") String access, @PathVariable UUID id,
                        @CookieValue(name = "refreshToken", required = false) String cookie,
                        @RequestBody Recovery request) {
        totp.adminRecover(auth.getName(), session(access), cookie, id, request.password(), request.code(),
                request.identityVerified(), request.reason());
    }

    private UUID session(String access) {
        return access.startsWith("Bearer ") ? jwt.extractSessionId(access.substring(7)) : null;
    }

    private ResponseEntity<Changed> changed(TotpService.FactorChange change, boolean rememberSession) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, AuthController.createCookie(change.refreshToken(), rememberSession).toString(),
                        AuthController.deviceCookie("", 0).toString())
                .body(new Changed(change.codes(), change.accessToken()));
    }
}

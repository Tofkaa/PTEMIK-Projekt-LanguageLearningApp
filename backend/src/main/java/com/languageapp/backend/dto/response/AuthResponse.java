package com.languageapp.backend.dto.response;

import com.languageapp.backend.enums.Role;
import lombok.AllArgsConstructor;
import lombok.Data;
import java.util.UUID;

@Data
@AllArgsConstructor
public class AuthResponse {
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String totpChallenge;
    private String accessToken;  // Short-lived JWT access token
    // The refresh token does not get placed here, as we send it within a HttpOnly Cookie
    private UUID userId;
    private String name;
    private String email;
    private Role role;
    private String userTag;
    private String friendCode;
    boolean isVerified;
    private UUID activeCourseId;
    private String activeCourseCode;

    public AuthResponse(String accessToken, UUID userId, String name, String email, Role role,
                        String userTag, String friendCode, boolean verified, UUID activeCourseId,
                        String activeCourseCode) {
        this(null, accessToken, userId, name, email, role, userTag, friendCode, verified, activeCourseId, activeCourseCode);
    }

    public static AuthResponse secondFactor(String challenge) {
        return new AuthResponse(challenge, null, null, null, null, null, null, null, false, null, null);
    }

    @Override public String toString() { return "AuthResponse[redacted]"; }
}

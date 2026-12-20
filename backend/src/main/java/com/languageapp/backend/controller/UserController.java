package com.languageapp.backend.controller;

import com.languageapp.backend.dto.request.*;
import com.languageapp.backend.dto.response.ProgressResponse;
import com.languageapp.backend.dto.response.UserResponse;
import com.languageapp.backend.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * REST controller for managing user profiles and tracking progress.
 */
@Slf4j
@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    /**
     * Retrieves the profile of the currently authenticated user.
     */
    @GetMapping("/me")
    public ResponseEntity<UserResponse> getCurrentUserProfile(Authentication authentication) {
        log.debug("REST request to get profile for authenticated user");
        return ResponseEntity.ok(userService.getUserProfile(authentication.getName()));
    }

    /**
     * Retrieves the learning progress of the currently authenticated user.
     */
    @GetMapping("/me/progress")
    public ResponseEntity<List<ProgressResponse>> getCurrentUserProgress(Authentication authentication) {
        log.debug("REST request to get progress for authenticated user");
        return ResponseEntity.ok(userService.getUserProgress(authentication.getName()));
    }

    @PutMapping("/me/preferences")
    public ResponseEntity<String> updatePreferences(@RequestBody UserPreferencesRequest request, Authentication authentication) {
        userService.updateUserPreferences(authentication.getName(), request.getPreferredDifficulty());
        return ResponseEntity.ok("Preferences updated successfully");
    }

    /**
     * Updates the authenticated user's active learning language (Course).
     */
    @PatchMapping("/me/active-course")
    public ResponseEntity<UserResponse> updateActiveCourse(
            @RequestParam(required=false) java.util.UUID courseId, @RequestParam(required=false) String courseCode,
            @RequestParam long expectedRevision, @RequestParam java.util.UUID intentId,
            Authentication authentication) {

        log.info("profile.course.requested");
        UserResponse updatedUser = userService.changeActiveCourse(authentication.getName(), courseId, courseCode, expectedRevision, intentId);
        return ResponseEntity.ok(updatedUser);
    }

    /**
     * Uploads and updates the authenticated user's profile picture.
     */
    @PostMapping(value = "/me/profile-picture", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<String> uploadProfilePicture(
            @RequestParam("file") MultipartFile file,
            Authentication authentication) {

        log.info("profile.picture.requested");

        String newImageUrl = userService.updateProfilePicture(authentication.getName(), file);

        return ResponseEntity.ok(newImageUrl);
    }

    @DeleteMapping("/me/profile-picture")
    public ResponseEntity<Void> deleteProfilePicture(Authentication authentication) {
        userService.deleteProfilePicture(authentication.getName());
        return ResponseEntity.noContent().build();
    }

    /**
     * Updates the authenticated user's display name and regenerates their tag.
     */
    @PutMapping("/me/name")
    public ResponseEntity<UserResponse> updateName(
            @RequestBody UpdateNameRequest request,
            Authentication authentication) {

        log.info("profile.name.requested");
        UserResponse updatedUser = userService.updateUserName(authentication.getName(), request.getName());
        return ResponseEntity.ok(updatedUser);
    }

    /**
     * Updates the authenticated user's password.
     */
    @PutMapping("/me/password")
    public ResponseEntity<String> changePassword(
            @RequestBody ChangePasswordRequest request,
            Authentication authentication) {

        log.info("profile.password.requested");
        userService.changePassword(
                authentication.getName(),
                request.getCurrentPassword(),
                request.getNewPassword(),
                request.getSecondFactorCode()
        );
        return ResponseEntity.ok("Jelszó sikeresen módosítva!");
    }

    @PostMapping("/me/email-change/request")
    public ResponseEntity<String> requestEmailChange(
            @RequestBody EmailChangeRequestDto request,
            Authentication authentication) {

        log.info("profile.email.change_requested");
        userService.requestEmailChange(
                authentication.getName(),
                request.getNewEmail(),
                request.getCurrentPassword(),
                request.getSecondFactorCode()
        );
        return ResponseEntity.ok("Ellenőrző kód elküldve az új e-mail címre!");
    }

    @PostMapping("/me/email-change/verify")
    public ResponseEntity<String> verifyEmailChange(
            @RequestBody EmailChangeVerifyDto request,
            Authentication authentication) {

        log.info("profile.email.verify_requested");
        userService.verifyEmailChange(authentication.getName(), request.getOtpCode());
        return ResponseEntity.ok("E-mail cím sikeresen frissítve!");
    }

    @GetMapping("/me/export")
    public ResponseEntity<Map<String, Object>> exportMyData(Authentication authentication) {
        Map<String, Object> data = userService.exportUserData(authentication.getName());
        return ResponseEntity.ok(data);
    }

    @DeleteMapping("/me")
    public ResponseEntity<Void> deleteMyAccount(
            @RequestBody DeleteAccountRequest request,
            Authentication authentication) {

        userService.deleteAndAnonymizeMyAccount(authentication.getName(), request.getPassword(), request.isConfirmed());

        return ResponseEntity.noContent().build();
    }
}

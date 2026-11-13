package com.languageapp.backend.controller;

import com.languageapp.backend.dto.response.OtherProfileResponse;
import com.languageapp.backend.service.OtherProfileService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class OtherProfileController {
    private final OtherProfileService profiles;

    @GetMapping("/{userId}/profile")
    public ResponseEntity<OtherProfileResponse> profile(@PathVariable UUID userId, Authentication auth) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(profiles.profile(auth.getName(), userId));
    }

    @GetMapping("/{userId}/profile/comparison")
    public ResponseEntity<List<OtherProfileResponse.Comparison>> comparison(@PathVariable UUID userId, Authentication auth) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(profiles.compare(auth.getName(), userId));
    }

    public record VisibilityRequest(@NotNull Boolean hideUserTag, @NotNull Boolean hideFriendCode) { }

    @PutMapping("/me/profile-visibility")
    public ResponseEntity<Void> updateVisibility(@Valid @RequestBody VisibilityRequest request, Authentication auth) {
        profiles.updateVisibility(auth.getName(), request.hideUserTag(), request.hideFriendCode());
        return ResponseEntity.noContent().build();
    }
}

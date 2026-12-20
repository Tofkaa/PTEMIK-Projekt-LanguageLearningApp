package com.languageapp.backend.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ManagedProfileMediaTest {
    private final CloudinaryStorageServiceImpl images = new CloudinaryStorageServiceImpl(
            "cloudinary://fixture:fixture@owned-cloud");

    @Test
    void recognizesOnlyOriginalProfileUploadsInTheConfiguredCloud() {
        assertEquals("languageapp/profiles/abc_123", images.managedProfilePublicId(
                        "https://res.cloudinary.com/owned-cloud/image/upload/v123/languageapp/profiles/abc_123.png")
                .orElseThrow());
        assertEquals("languageapp/profiles/abc", images.managedProfilePublicId(
                "https://res.cloudinary.com/owned-cloud/image/upload/languageapp/profiles/abc.jpg").orElseThrow());
    }

    @Test
    void foreignCloudsExternalAvatarsAndAmbiguousPathsCannotBecomeDeletionTargets() {
        assertTrue(images.managedProfilePublicId(null).isEmpty());
        for (String url : java.util.List.of("https://example.test/avatar.png",
                "https://res.cloudinary.com/other-cloud/image/upload/languageapp/profiles/abc.png",
                "https://res.cloudinary.com/owned-cloud/image/upload/languageapp/curriculum/abc.png",
                "http://res.cloudinary.com/owned-cloud/image/upload/languageapp/profiles/abc.png",
                "https://res.cloudinary.com/owned-cloud/image/upload/languageapp/profiles/../other.png",
                "https://res.cloudinary.com/owned-cloud/image/upload/languageapp/profiles/a%2fb.png",
                "https://res.cloudinary.com/owned-cloud/image/upload/languageapp/profiles/abc.png?token=private",
                "https://res.cloudinary.com/owned-cloud/image/upload/w_100/languageapp/profiles/abc.png"))
            assertTrue(images.managedProfilePublicId(url).isEmpty(), url);
    }

    @Test
    void invalidPublicIdsAreRejectedBeforeAnyProviderCall() {
        assertThrows(java.io.IOException.class, () -> images.deleteProfileImage("languageapp/curriculum/other"));
        assertThrows(java.io.IOException.class, () -> images.deleteProfileImage("languageapp/profiles/../other"));
    }
}

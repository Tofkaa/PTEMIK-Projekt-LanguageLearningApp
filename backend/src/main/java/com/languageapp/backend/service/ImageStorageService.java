package com.languageapp.backend.service;

import java.io.IOException;

public interface ImageStorageService {
    /** Accepts only the PNG pixels produced by ProfileImageSanitizer. */
    String uploadProfileImage(byte[] png) throws IOException;
    java.util.Optional<String> managedProfilePublicId(String url);
    void deleteProfileImage(String publicId) throws IOException;
}

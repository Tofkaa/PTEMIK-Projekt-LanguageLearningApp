package com.languageapp.backend.service;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.Map;

@Slf4j
@Service
public class CloudinaryStorageServiceImpl implements ImageStorageService {

    private final Cloudinary cloudinary;

    public CloudinaryStorageServiceImpl(@Value("${cloudinary.url}") String cloudinaryUrl) {
        this.cloudinary = new Cloudinary(cloudinaryUrl);
    }

    @Override
    @org.springframework.transaction.annotation.Transactional(propagation =
            org.springframework.transaction.annotation.Propagation.NEVER)
    public String uploadProfileImage(byte[] png) throws IOException {
        Map<?, ?> uploadResult = cloudinary.uploader().upload(png, ObjectUtils.asMap(
                "folder", "languageapp/profiles",
                "resource_type", "image",
                "format", "png",
                "connect_timeout", 3000,
                "connection_request_timeout", 2000,
                "timeout", 10000
        ));

        Object value = uploadResult.get("secure_url");
        if (!(value instanceof String url)) throw new IOException("Image provider returned no secure URL");
        try {
            var uri = java.net.URI.create(url);
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null)
                throw new IllegalArgumentException();
            return url;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Image provider returned an invalid secure URL");
        }
    }

    @Override
    public java.util.Optional<String> managedProfilePublicId(String url) {
        if (url == null) return java.util.Optional.empty();
        try {
            var uri = java.net.URI.create(url);
            String prefix = "/" + cloudinary.config.cloudName + "/image/upload/";
            if (!"https".equals(uri.getScheme()) || !"res.cloudinary.com".equals(uri.getHost()) ||
                    uri.getUserInfo() != null || uri.getPort() != -1 || uri.getQuery() != null ||
                    uri.getFragment() != null || !uri.getRawPath().startsWith(prefix))
                return java.util.Optional.empty();
            String path = uri.getRawPath().substring(prefix.length()).replaceFirst("^v[0-9]+/", "");
            if (!path.matches("languageapp/profiles/[A-Za-z0-9_-]+\\.(png|jpg|jpeg|webp)"))
                return java.util.Optional.empty();
            return java.util.Optional.of(path.substring(0, path.lastIndexOf('.')));
        } catch (IllegalArgumentException invalid) {
            return java.util.Optional.empty();
        }
    }

    @Override
    @org.springframework.transaction.annotation.Transactional(propagation =
            org.springframework.transaction.annotation.Propagation.NEVER)
    public void deleteProfileImage(String publicId) throws IOException {
        if (publicId == null || !publicId.matches("languageapp/profiles/[A-Za-z0-9_-]+"))
            throw new IOException("Invalid managed profile asset");
        var result = cloudinary.uploader()
                .destroy(publicId, ObjectUtils.asMap("resource_type", "image", "invalidate", true,
                        "connect_timeout", 3000, "connection_request_timeout", 2000, "timeout", 10000));
        if (!java.util.Set.of("ok", "not found").contains(result.get("result")))
            throw new IOException("Image deletion was not acknowledged");
    }
}

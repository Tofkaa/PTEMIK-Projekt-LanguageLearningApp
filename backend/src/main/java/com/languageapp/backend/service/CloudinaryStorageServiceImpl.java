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
        String id = java.util.UUID.randomUUID().toString();
        Map<?, ?> uploadResult = cloudinary.uploader().upload(png, ObjectUtils.asMap(
                "folder", "languageapp/profiles",
                "public_id", id,
                "overwrite", false,
                "resource_type", "image",
                "format", "png",
                "connect_timeout", 3000,
                "connection_request_timeout", 2000,
                "timeout", 10000
        ));

        String expected = "languageapp/profiles/" + id;
        if (uploadResult == null || !expected.equals(uploadResult.get("public_id"))
                || !(uploadResult.get("secure_url") instanceof String url)
                || !url.endsWith(".png") || managedProfilePublicId(url).filter(expected::equals).isEmpty())
            throw new IOException("Unexpected profile image response");
        return url;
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

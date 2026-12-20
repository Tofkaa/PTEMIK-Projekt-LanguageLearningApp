package com.languageapp.backend.service;

import com.cloudinary.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CloudinaryTimeoutTest {
    @Test
    void uploadSetsConnectPoolAndReadBoundsAndRequiresHttps() throws Exception {
        var service = new CloudinaryStorageServiceImpl("cloudinary://test-key:test-secret@test-cloud");
        Cloudinary sdk = spy((Cloudinary) ReflectionTestUtils.getField(service, "cloudinary"));
        Uploader uploader = mock(Uploader.class);
        doReturn(uploader).when(sdk).uploader();
        ReflectionTestUtils.setField(service, "cloudinary", sdk);
        String base = "https://res.cloudinary.com/test-cloud/image/upload/v123/";
        when(uploader.upload(any(byte[].class), anyMap())).thenAnswer(call -> {
            String id = "languageapp/profiles/" + call.<Map<?, ?>>getArgument(1).get("public_id");
            return Map.of("secure_url", base + id + ".png", "public_id", id);
        });
        String url = service.uploadProfileImage(new byte[]{1});
        var options = ArgumentCaptor.forClass(Map.class);
        verify(uploader).upload(any(byte[].class), options.capture());
        assertEquals(base + "languageapp/profiles/" + options.getValue().get("public_id") + ".png", url);
        assertEquals(false, options.getValue().get("overwrite"));
        assertEquals(3000, options.getValue().get("connect_timeout"));
        assertEquals(2000, options.getValue().get("connection_request_timeout"));
        assertEquals(10000, options.getValue().get("timeout"));
        for (String invalid : java.util.List.of("http://unsafe.example.test/photo",
                "https://images.example.test/profile.png", base + "languageapp/curriculum/a.png", url)) {
            doAnswer(call -> Map.of("secure_url", invalid, "public_id",
                    "languageapp/profiles/" + call.<Map<?, ?>>getArgument(1).get("public_id")))
                    .when(uploader).upload(any(byte[].class), anyMap());
            assertThrows(java.io.IOException.class, () -> service.uploadProfileImage(new byte[]{1}));
        }
    }
}

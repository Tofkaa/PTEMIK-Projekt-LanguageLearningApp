package com.languageapp.backend.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import java.time.Instant;
import java.util.UUID;

@Data
@AllArgsConstructor
public class FriendRequestDTO {
    private UUID friendshipId; // Ez kell majd a kérelem elfogadásához/elutasításához
    private String senderName;
    private String senderTag;
    private Instant sentAt;
    private UUID senderId;
    private String profilePictureUrl;
}

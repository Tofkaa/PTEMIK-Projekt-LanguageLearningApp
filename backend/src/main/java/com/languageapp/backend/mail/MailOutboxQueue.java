package com.languageapp.backend.mail;

import com.languageapp.backend.entity.*;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.repository.MailOutboxRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * The intent and its originating security operation must commit or roll back together.
 */
@Service
@RequiredArgsConstructor
public class MailOutboxQueue {
    private final MailOutboxRepository rows;
    private final MailDeliveryPolicy policy;
    private final MailOutboxCrypto crypto;
    private final EntityManager em;
    private final Clock clock;

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(UUID owner, MailKind kind, MailPayload payload) {
        // Make freshly persisted tokens visible to every validation repository, still in the same transaction.
        em.flush();
        var valid = policy.resolve(owner, kind, payload)
                .orElseThrow(() -> new BadRequestException("A biztonsági kérelem már nem érvényes."));
        var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        var expires = (kind.notice() ? valid.expires() : valid.expires().minusSeconds(30)).truncatedTo(
                ChronoUnit.MILLIS);
        if (!expires.isAfter(now))
            throw new BadRequestException("A biztonsági kérelem lejárt. Kérj új kódot vagy linket.");
        String key = crypto.intent(crypto.activeKeyId(), owner, kind, valid.reference(), payload.recipient());
        if (rows.existsByDedupKey(key)) return;
        var id = UUID.randomUUID();
        var sealed = crypto.seal(id, owner, kind, expires, payload);
        var row = new MailOutboxEntry();
        row.setId(id);
        row.setOwner(em.getReference(User.class, owner));
        row.setKind(kind);
        row.setState(MailState.PENDING);
        row.setDedupKey(key);
        row.setKeyId(sealed.keyId());
        row.setEncryptedPayload(sealed.bytes());
        row.setCreatedAt(now);
        row.setExpiresAt(expires);
        row.setNextAttemptAt(now);
        rows.save(row);
    }
}

package com.languageapp.backend.service;

import com.languageapp.backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.*;
import java.sql.Timestamp;
import java.util.*;

@Service
@RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class ProfileMediaCleanup {
    private final JdbcTemplate jdbc;
    private final ImageStorageService images;
    private final UserRepository users;
    private final PlatformTransactionManager transactions;
    private final Clock clock;
    private final io.micrometer.core.instrument.MeterRegistry metrics;

    @jakarta.annotation.PostConstruct
    void instrument() {
        io.micrometer.core.instrument.Gauge.builder("app.media.cleanup.pending", this,
                        value -> value.jdbc.queryForObject("select count(*) from media_deletion_tasks", Long.class))
                .register(metrics);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(String url) {
        images.managedProfilePublicId(url).ifPresent(id -> jdbc.update(
                "insert into media_deletion_tasks(public_id,created_at,next_attempt_at,attempts) values(?,?,?,0) on " +
                        "conflict(public_id) do nothing",
                id, Timestamp.from(clock.instant()), Timestamp.from(clock.instant())));
    }

    @Transactional
    public boolean adoptUploaded(UUID userId, String url) {
        var user = users.findForSessionUpdate(userId).orElse(null);
        if (user == null || !user.isActive()) {
            enqueue(url);
            return false;
        }
        if (!Objects.equals(user.getProfilePictureUrl(), url)) enqueue(user.getProfilePictureUrl());
        user.setProfilePictureUrl(url);
        users.saveAndFlush(user);
        return true;
    }

    public int drain() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Media cleanup must run outside a transaction");
        var tx = new TransactionTemplate(transactions);
        tx.setTimeout(5);
        int completed = 0;
        // One provider call at a time per scheduled worker; fixed batch and lease fence across replicas.
        for (int i = 0; i < 10 && !Thread.currentThread().isInterrupted(); i++) {
            UUID token = UUID.randomUUID();
            Instant now = clock.instant();
            var claimed = tx.execute(status -> jdbc.queryForList("""
                    update media_deletion_tasks set lease_token=?,lease_until=?,attempts=attempts+1
                    where public_id=(select public_id from media_deletion_tasks where next_attempt_at<=? and (lease_until is null or lease_until<=?) order by next_attempt_at,public_id for update skip locked limit 1)
                    returning public_id
                    """, token, Timestamp.from(now.plusSeconds(60)), Timestamp.from(now), Timestamp.from(now)));
            if (claimed.isEmpty()) break;
            String id = (String) claimed.getFirst().get("public_id");
            boolean success;
            try {
                images.deleteProfileImage(id);
                success = true;
            } catch (Exception failed) {
                success = false;
            }
            if (success) {
                int removed = tx.execute(
                        status -> jdbc.update("delete from media_deletion_tasks where public_id=? and lease_token=?",
                                id, token));
                completed += removed;
                if (removed == 1) metrics.counter("app.media.cleanup.completed").increment();
            } else {
                tx.execute(status -> jdbc.update(
                        "update media_deletion_tasks set lease_until=null,lease_token=null,next_attempt_at=? where " +
                                "public_id=? and lease_token=?",
                        Timestamp.from(clock.instant().plusSeconds(3600)), id, token));
                metrics.counter("app.media.cleanup.failures").increment();
                log.warn("media.cleanup.retry_scheduled");
            }
        }
        return completed;
    }
}

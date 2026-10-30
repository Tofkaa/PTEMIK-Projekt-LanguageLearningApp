package com.languageapp.backend.repository;

import com.languageapp.backend.entity.MailOutboxEntry;
import org.springframework.data.jpa.repository.*;
import java.util.*;

public interface MailOutboxRepository extends JpaRepository<MailOutboxEntry,UUID> {
    boolean existsByDedupKey(String key);
    List<MailOutboxEntry> findByOwner_UserIdOrderByCreatedAtDesc(UUID owner);
    @Modifying(flushAutomatically=true) @Query("delete from MailOutboxEntry m where m.owner.userId=:owner")
    int purgeOwned(@org.springframework.data.repository.query.Param("owner")UUID owner);
}

package com.languageapp.backend.repository;

import com.languageapp.backend.entity.Achievement;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;
import java.util.Collection;
import java.util.List;

@Repository
public interface AchievementRepository extends JpaRepository<Achievement, UUID> {
    List<Achievement> findByNameIn(Collection<String> names);

    @org.springframework.data.jpa.repository.Query(value="select 1 from pg_advisory_xact_lock(72426002)",nativeQuery=true)
    int lockBootstrapImports();
}

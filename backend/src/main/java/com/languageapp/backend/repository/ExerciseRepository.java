package com.languageapp.backend.repository;

import com.languageapp.backend.entity.Exercise;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ExerciseRepository extends JpaRepository<Exercise, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Exercise e where e.exerciseId = :id")
    Optional<Exercise> findForUpdate(UUID id);

    List<Exercise> findByLessonLessonId(UUID lessonId);

    List<Exercise> findByLessonLessonIdAndDifficulty(UUID lessonId, String difficulty);
}

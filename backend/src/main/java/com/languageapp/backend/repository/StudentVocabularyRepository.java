package com.languageapp.backend.repository;

import com.languageapp.backend.entity.Course;
import com.languageapp.backend.entity.StudentVocabulary;
import com.languageapp.backend.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository interface for managing student vocabulary entries.
 */
@Repository
public interface StudentVocabularyRepository extends JpaRepository<StudentVocabulary, UUID> {
    record LookupWord(java.util.UUID id, String word, String translation, int level, java.time.Instant nextPractice,
                      boolean personalMeaning) {
        public LookupWord(java.util.UUID id, String word, String translation, int level,
                java.time.Instant nextPractice) {
            this(id, word, translation, level, nextPractice, false);
        }
    }

    @Query("select new com.languageapp.backend.repository.StudentVocabularyRepository$LookupWord(v.vocabularyId,v" +
            ".word,v.translation,v.srsLevel,v.nextPracticeAt,v.personalMeaning) " +
            "from StudentVocabulary v where v.user.userId=:userId and v.course.courseId=:courseId " +
            "and v.suspended=false and cast(function('normalize',lower(trim(v.word))) as string) in :words")
    java.util.List<LookupWord> findLookupWordSnapshots(java.util.UUID userId, java.util.UUID courseId,
            java.util.Collection<String> words);

    @Query("select v from StudentVocabulary v where v.user.userId=:userId and v.course.courseId=:courseId " +
            "and cast(function('normalize',lower(trim(v.word))) as string) in :words")
    java.util.List<StudentVocabulary> findLookupWords(java.util.UUID userId, java.util.UUID courseId,
            java.util.Collection<String> words);


    // --- GLOBÁLIS METÓDUSOK (AchievementService és Tesztek használják) ---

    @Query("select count(v) from StudentVocabulary v where v.user.userId=:userId and v.personalMeaning=false")
    long countByUser_UserId(UUID userId);

    @Query("select count(v) from StudentVocabulary v where v.user.userId=:userId and v.srsLevel>=:srsLevel and v" +
            ".personalMeaning=false")
    long countByUser_UserIdAndSrsLevelGreaterThanEqual(UUID userId, int srsLevel);

    List<StudentVocabulary> findAllByUser(User user);


    // --- KURZUS-SPECIFIKUS METÓDUSOK (VocabularyService használja a többnyelvűséghez) ---

    /**
     * Retrieves the saved vocabulary for a specific user and course, ordered by acquisition date.
     */
    List<StudentVocabulary> findAllByUser_UserIdAndCourse_CourseIdOrderByFirstSeenAtDesc(UUID userId, UUID courseId);

    /**
     * Checks for the existence of a word in a user's active course vocabulary to prevent duplicates.
     */
    @Query("select v from StudentVocabulary v where v.user.userId=:userId and v.course.courseId=:courseId " +
            "and cast(function('normalize',lower(trim(v.word))) as string)=" +
            "cast(function('normalize',lower(trim(:word))) as string)")
    Optional<StudentVocabulary> findByUser_UserIdAndCourse_CourseIdAndWordIgnoreCase(
            @Param("userId") UUID userId, @Param("courseId") UUID courseId, @Param("word") String word);

    /**
     * Fetches vocabulary items scheduled for review up to the specified time for a specific course.
     */
    @Query("select v from StudentVocabulary v where v.user.userId=:userId and v.course.courseId=:courseId and v" +
            ".nextPracticeAt<=:time and v.suspended=false order by v.nextPracticeAt asc,v.vocabularyId asc")
    List<StudentVocabulary> findAllByUser_UserIdAndCourse_CourseIdAndNextPracticeAtLessThanEqualOrderByNextPracticeAtAsc(
            UUID userId, UUID courseId, Instant time);

    /**
     * Retrieves all dictionary entries for the user filtered by their active course.
     */
    List<StudentVocabulary> findAllByUserAndCourse(User user, Course course);

    @Query("select v from StudentVocabulary v where v.user.userId=:userId and v.course.courseId=:courseId and v" +
            ".nextPracticeAt<=:time and v.suspended=false order by v.nextPracticeAt asc,v.vocabularyId asc")
    List<StudentVocabulary> findAllByUser_UserIdAndCourse_CourseIdAndNextPracticeAtLessThanEqualOrderByNextPracticeAtAsc(
            UUID userId, UUID courseId, Instant time, org.springframework.data.domain.Pageable page);

    @Query("select v from StudentVocabulary v where v.user=:user and v.course=:course and v.suspended=false order by " +
            "v.vocabularyId")
    List<StudentVocabulary> findAllByUserAndCourse(User user, Course course,
            org.springframework.data.domain.Pageable page);

    @Query("select count(v) from StudentVocabulary v where v.user.userId=:userId and v.nextPracticeAt<=:time and v" +
            ".suspended=false")
    long countByUser_UserIdAndNextPracticeAtLessThanEqual(UUID userId, Instant time);

    @Query("select count(v) from StudentVocabulary v where v.user.userId=:userId and v.course.courseId=:courseId and " +
            "v.nextPracticeAt<=:time and v.suspended=false")
    long countByUser_UserIdAndCourse_CourseIdAndNextPracticeAtLessThanEqual(UUID userId, UUID courseId, Instant time);
}

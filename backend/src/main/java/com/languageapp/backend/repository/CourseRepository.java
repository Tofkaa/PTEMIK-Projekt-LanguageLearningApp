package com.languageapp.backend.repository;

import com.languageapp.backend.entity.Course;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface CourseRepository extends JpaRepository<Course, UUID> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select c from Course c where c.courseId=:id")
    Optional<Course> findForUpdate(@org.springframework.data.repository.query.Param("id") UUID id);
    @org.springframework.data.jpa.repository.Query("select c from Course c where lower(c.languageCode)=lower(:languageCode) order by c.courseId")
    java.util.List<Course> findByLanguageCode(@org.springframework.data.repository.query.Param("languageCode") String languageCode,
                                            org.springframework.data.domain.Pageable page);
    Optional<Course> findFirstByDefaultCourseTrueAndIsActiveTrue();

    /** Legacy callers must never silently select one of several courses for a language. */
    default Optional<Course> findByLanguageCode(String languageCode) {
        var matches = findByLanguageCode(languageCode, org.springframework.data.domain.PageRequest.of(0, 2));
        if (matches.size() > 1) throw new com.languageapp.backend.exception.BadRequestException(
                "Ehhez a nyelvhez több kurzus tartozik. Válassz kurzusazonosítóval.");
        return matches.stream().findFirst();
    }
}

package com.languageapp.backend.service;

import com.languageapp.backend.entity.Course;
import com.languageapp.backend.repository.CourseRepository;
import com.languageapp.backend.exception.*;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourseSelectionTest {
    CourseRepository courses = mock(CourseRepository.class, CALLS_REAL_METHODS);

    Course course(String language) {
        var c = new Course();
        c.setCourseId(UUID.randomUUID());
        c.setLanguageCode(language);
        return c;
    }

    @Test
    void explicitIdDistinguishesCoursesForTheSameLanguage() {
        Course a = course("de"), b = course("de");
        when(courses.findById(a.getCourseId())).thenReturn(Optional.of(a));
        when(courses.findById(b.getCourseId())).thenReturn(Optional.of(b));
        assertSame(a, CourseSelection.selectable(courses, a.getCourseId(), null));
        assertSame(b, CourseSelection.selectable(courses, b.getCourseId(), null));
        verify(courses, never()).findByLanguageCode(anyString(), any(Pageable.class));
    }

    @Test
    void ambiguousLegacyLanguageIsRejectedInsteadOfChoosingAnArbitraryCourse() {
        when(courses.findByLanguageCode(eq("en"), any(Pageable.class))).thenReturn(List.of(course("en"), course("en")));
        assertThrows(BadRequestException.class, () -> CourseSelection.resolve(courses, null, " EN "));
    }

    @Test
    void unambiguousLegacyRequestsRemainSupported() {
        var c = course("es");
        when(courses.findByLanguageCode(eq("es"), any(Pageable.class))).thenReturn(List.of(c));
        assertSame(c, CourseSelection.selectable(courses, null, " ES "));
    }

    @Test
    void defaultIsConfiguredDataRatherThanAFixedLanguage() {
        var c = course("it");
        when(courses.findFirstByDefaultCourseTrueAndIsActiveTrue()).thenReturn(Optional.of(c));
        assertSame(c, CourseSelection.selectable(courses, null, null));
    }

    @Test
    void missingDefaultOrUnknownIdCannotSilentlySelectAnotherCourse() {
        assertThrows(BadRequestException.class, () -> CourseSelection.resolve(courses, null, null));
        assertThrows(ResourceNotFoundException.class, () -> CourseSelection.resolve(courses, UUID.randomUUID(), null));
    }

    @Test
    void anInactiveCourseCanBeAnAdminImportTargetButCannotBeSelectedForLearning() {
        var c = course("fr");
        c.setActive(false);
        when(courses.findById(c.getCourseId())).thenReturn(Optional.of(c));
        assertSame(c, CourseSelection.resolve(courses, c.getCourseId(), null));
        assertThrows(BadRequestException.class, () -> CourseSelection.selectable(courses, c.getCourseId(), null));
    }

    @Test
    void contradictoryCourseIdAndLanguageAreRejected() {
        var c = course("de");
        when(courses.findById(c.getCourseId())).thenReturn(Optional.of(c));
        assertThrows(BadRequestException.class, () -> CourseSelection.resolve(courses, c.getCourseId(), "en"));
    }
}

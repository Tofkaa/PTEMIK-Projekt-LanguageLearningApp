package com.languageapp.backend.service;

import com.languageapp.backend.dto.response.CourseAdminResponse;
import com.languageapp.backend.enums.CourseStatus;
import com.languageapp.backend.exception.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourseAdminServiceTest {
    CourseAdminStore store = mock(CourseAdminStore.class);
    SharedDictionaryService translations = mock(SharedDictionaryService.class);
    CourseAdminService service = new CourseAdminService(store, translations);
    UUID id = UUID.randomUUID();

    CourseAdminResponse snapshot(boolean dictionary, String word) {
        return new CourseAdminResponse(id, 3, "Italian", "it", "Olasz", null, CourseStatus.DRAFT, false, dictionary,
                "it", word, false, null);
    }

    @Test
    void dictionaryFailureNeverPublishesTheCourse() {
        when(store.get(id)).thenReturn(snapshot(true, "mela"));
        when(translations.translateAll("it", List.of("mela"))).thenThrow(new TranslationUnavailableException());
        assertThrows(TranslationUnavailableException.class,
                () -> service.status(id, new CourseAdminService.Status(3, CourseStatus.PUBLISHED), "admin"));
        verify(store, never()).status(any(), anyLong(), any(), anyString());
    }

    @Test
    void coursesWithoutAnExternalDictionaryNeedNoProviderCall() {
        when(store.get(id)).thenReturn(snapshot(false, null));
        service.status(id, new CourseAdminService.Status(3, CourseStatus.PUBLISHED), "admin");
        verifyNoInteractions(translations);
        verify(store).status(id, 3, CourseStatus.PUBLISHED, "admin");
    }

    @Test
    void missingProbeWordAndStaleVersionsAreRejectedBeforeProviderIo() {
        when(store.get(id)).thenReturn(snapshot(true, null));
        assertThrows(BadRequestException.class, () -> service.probe(id, new CourseAdminService.Version(3)));
        assertThrows(ConflictException.class, () -> service.probe(id, new CourseAdminService.Version(2)));
        verifyNoInteractions(translations);
    }

    @Test
    void usesTheConfiguredLanguageRatherThanTheUsersActiveCourse() {
        when(store.get(id)).thenReturn(snapshot(true, "mela"));
        when(translations.translateAll("it", List.of("mela"))).thenReturn(Map.of("mela", "alma"));
        assertEquals("alma", service.probe(id, new CourseAdminService.Version(3)).translation());
    }
}

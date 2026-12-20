package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.CourseSettingsRequest;
import com.languageapp.backend.dto.response.CourseAdminResponse;
import com.languageapp.backend.enums.CourseStatus;
import com.languageapp.backend.exception.*;
import com.languageapp.backend.validation.CourseSettingsRules;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.util.*;

/**
 * Coordinates validated course settings and optional dictionary probes.
 * <p>
 * Provider calls run outside database transactions. The store then performs
 * the version-checked mutation and its audit event in one short transaction;
 * an earlier probe never authorizes overwriting a concurrently changed course.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class CourseAdminService {
    private final CourseAdminStore store;
    private final SharedDictionaryService translations;

    public record Version(long version) {
    }

    public record Status(long version, CourseStatus status) {
    }

    public record Probe(String word, String translation) {
    }

    public CourseAdminResponse get(UUID id) {
        return store.get(id);
    }

    public CourseAdminResponse create(CourseSettingsRequest request, String actor) {
        return store.create(CourseSettingsRules.validated(request), actor);
    }

    public CourseAdminResponse update(UUID id, CourseSettingsRequest value, String actor) {
        var request = CourseSettingsRules.validated(value);
        var previous = version(id, request.version());
        if (previous.status() == CourseStatus.PUBLISHED && request.dictionaryEnabled()
                && (!previous.dictionaryEnabled() ||
                !previous.dictionaryLanguageCode().equalsIgnoreCase(request.dictionaryLanguageCode())))
            probe(request.dictionaryLanguageCode(), request.dictionaryProbeWord());
        return store.update(id, request, actor);
    }

    public CourseAdminResponse status(UUID id, Status request, String actor) {
        var snapshot = version(id, request.version());
        if (request.status() == CourseStatus.PUBLISHED && snapshot.dictionaryEnabled())
            probe(snapshot.dictionaryLanguageCode(), snapshot.dictionaryProbeWord());
        return store.status(id, request.version(), request.status(), actor);
    }

    public CourseAdminResponse makeDefault(UUID id, Version request, String actor) {
        return store.makeDefault(id, request.version(), actor);
    }

    public Probe probe(UUID id, Version request) {
        var snapshot = version(id, request.version());
        if (!snapshot.dictionaryEnabled()) throw new BadRequestException("A kurzus külső szótára nincs bekapcsolva.");
        return probe(snapshot.dictionaryLanguageCode(), snapshot.dictionaryProbeWord());
    }

    private Probe probe(String language, String word) {
        if (word == null || word.isBlank())
            throw new BadRequestException("Adj meg próbaszót a kurzus nyelvén a szótár ellenőrzéséhez.");
        var result = translations.translateAll(language, List.of(word));
        String translation = result.get(word);
        if (translation == null || translation.isBlank()) throw new TranslationUnavailableException();
        return new Probe(word, translation);
    }

    private CourseAdminResponse version(UUID id, long version) {
        var value = store.get(id);
        if (version < 0 || value.version() != version)
            throw new ConflictException("A kurzus közben megváltozott. Töltsd újra a kurzus adatait.");
        return value;
    }
}

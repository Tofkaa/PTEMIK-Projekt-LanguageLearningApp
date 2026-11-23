package com.languageapp.backend.controller;

import com.languageapp.backend.dto.request.DynamicPracticeSubmitRequest;
import com.languageapp.backend.dto.request.VocabularyLookupRequest;
import com.languageapp.backend.dto.request.VocabularyPracticeRequest;
import com.languageapp.backend.dto.response.DynamicExerciseDTO;
import com.languageapp.backend.dto.response.VocabularyDetailDTO;
import com.languageapp.backend.dto.response.VocabularyResponse;
import com.languageapp.backend.service.VocabularyService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/vocabulary")
@RequiredArgsConstructor
public class VocabularyController {

    private final VocabularyService vocabularyService;
    private final com.languageapp.backend.service.ListReadService lists;
    private final com.languageapp.backend.service.DynamicPracticeService practice;

    private final com.languageapp.backend.service.PersonalVocabularyService personal;

    @GetMapping("/limits")
    public Object limits(Principal principal) {
        return personal.limits(principal.getName());
    }

    @PostMapping("/cards")
    public Object createCard(Principal principal,
            @Valid @RequestBody com.languageapp.backend.service.PersonalVocabularyService.Save request) {
        return personal.create(principal.getName(), request);
    }

    @PutMapping("/cards/{id}")
    public Object updateCard(Principal principal, @PathVariable UUID id,
            @Valid @RequestBody com.languageapp.backend.service.PersonalVocabularyService.Save request) {
        return personal.update(principal.getName(), id, request);
    }

    @DeleteMapping("/cards/{id}")
    public ResponseEntity<Void> deleteCard(Principal principal, @PathVariable UUID id, @RequestParam UUID courseId,
            @RequestParam long version) {
        personal.delete(principal.getName(), id, courseId, version);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/suggest")
    public Object suggest(Principal principal,
            @Valid @RequestBody com.languageapp.backend.service.PersonalVocabularyService.Suggest request) {
        return personal.suggest(personal.context(principal.getName(), request), request);
    }

    @PostMapping("/lookup")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<VocabularyResponse> lookupWord(
            Authentication authentication,
            @Valid @RequestBody VocabularyLookupRequest request) {

        VocabularyResponse response = vocabularyService.lookupAndSaveWord(
                authentication.getName(),
                request.getWord(),
                request.getSource(), request.getCourseId()
        );

        return ResponseEntity.ok(response);
    }

    @PostMapping("/{id}/practice")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<VocabularyResponse> recordPractice(
            @PathVariable UUID id,
            Authentication authentication,
            @Valid @RequestBody VocabularyPracticeRequest request) {

        VocabularyResponse response = vocabularyService.recordPracticeResult(
                id,
                authentication.getName(),
                request.getIsCorrect(), request.getCourseId()
        );
        return ResponseEntity.ok(response);
    }

    @GetMapping("/due")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<VocabularyResponse>> getDueVocabulary(Authentication authentication,
            @RequestParam(required = false) UUID courseId) {
        List<VocabularyResponse> dueWords = vocabularyService.getDueVocabularyForToday(authentication.getName(),
                courseId);
        return ResponseEntity.ok(dueWords);
    }

    @GetMapping("/learned")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Integer>> getVocabularyMap(Authentication authentication,
            @RequestParam(required = false) UUID courseId) {
        Map<String, Integer> vocabMap = vocabularyService.getVocabularyMap(authentication.getName(), courseId);
        return ResponseEntity.ok(vocabMap);
    }

    @PostMapping("/known-batch")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Void> addKnownWordsBatch(
            Authentication authentication,
            @Valid @RequestBody com.languageapp.backend.dto.request.KnownWordsRequest request) {

        vocabularyService.addKnownWordsBatch(authentication.getName(), request.getWords(), request.getCourseId());
        return ResponseEntity.ok().build();
    }

    @GetMapping("/hub")
    public ResponseEntity<com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.ListViews.VocabularyRow>> getVocabularyHub(
            Principal principal, @RequestParam(required = false) UUID courseId,
            @RequestParam Map<String, String> params) {
        return ResponseEntity.ok(lists.vocabulary(principal.getName(), courseId,
                com.languageapp.backend.dto.request.ListQuery.of(params, "ASC"), params.getOrDefault("origin", "ALL"),
                Boolean.parseBoolean(params.getOrDefault("practice", "false")), params.getOrDefault("srsLevel", "ALL"),
                params.getOrDefault("orderBy", "NEXT_PRACTICE")));
    }

    public record StartRequest(@jakarta.validation.constraints.NotNull UUID courseId) {
    }

    @PostMapping("/practice/start")
    public ResponseEntity<com.languageapp.backend.service.DynamicPracticeService.Start> start(Principal principal,
            @Valid @RequestBody StartRequest request) {
        return ResponseEntity.ok(practice.start(principal.getName(), request.courseId()));
    }

    @PostMapping("/practice/check")
    public ResponseEntity<com.languageapp.backend.service.DynamicPracticeService.Checked> check(Principal principal,
            @Valid @RequestBody com.languageapp.backend.dto.request.DynamicPracticeCheckRequest request) {
        return ResponseEntity.ok(practice.check(principal.getName(), request));
    }

    @PostMapping("/practice/submit")
    public ResponseEntity<com.languageapp.backend.dto.response.DynamicPracticeResult> submitDynamicPractice(
            Principal principal, @Valid @RequestBody DynamicPracticeSubmitRequest request) {
        return ResponseEntity.ok(practice.submit(principal.getName(), request));
    }

    @PostMapping("/practice/{attemptId}/exercises/{exerciseId}/match")
    public com.languageapp.backend.validation.WordMatching.Status matchPair(
            Principal principal, @PathVariable UUID attemptId, @PathVariable UUID exerciseId,
            @RequestBody com.languageapp.backend.validation.WordMatching.Move move) {
        return practice.match(principal.getName(), attemptId, exerciseId, move);
    }
}

package com.languageapp.backend.controller;

import com.languageapp.backend.dto.response.CourseAdminResponse;
import com.languageapp.backend.service.CurriculumEditorService;
import com.languageapp.backend.service.CurriculumEditorService.Change;
import com.languageapp.backend.service.CurriculumEditorService.CoursePackage;
import com.languageapp.backend.service.CurriculumEditorService.CoursePreview;
import com.languageapp.backend.service.CurriculumEditorService.Editable;
import com.languageapp.backend.service.CurriculumEditorService.Level;
import com.languageapp.backend.service.CurriculumEditorService.Transfer;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/admin/curriculum")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class CurriculumEditorController {
    private final CurriculumEditorService editor;

    @GetMapping("/editor/{level}/{id}")
    public Editable get(@PathVariable Level level, @PathVariable UUID id) {
        return editor.get(level, id);
    }

    @PutMapping("/editor/{level}/{id}")
    public UUID save(@PathVariable Level level, @PathVariable UUID id, @RequestBody Change change, Authentication actor) {
        return editor.save(level, id, change, actor.getName());
    }

    @PostMapping("/exercise/{id}/transfer")
    public UUID transfer(@PathVariable UUID id, @RequestBody Transfer request, Authentication actor) {
        return editor.transfer(id, request, actor.getName());
    }

    @GetMapping("/course/{id}/export")
    public CoursePackage exportCourse(@PathVariable UUID id) {
        return editor.exportCourse(id);
    }

    @PostMapping("/course/import/preview")
    public CoursePreview previewCourse(@RequestBody CoursePackage document) {
        return editor.previewCourse(document);
    }

    @PostMapping("/course/import")
    public CourseAdminResponse importCourse(@RequestBody CoursePackage document, Authentication actor) {
        return editor.importCourse(document, actor.getName());
    }
}

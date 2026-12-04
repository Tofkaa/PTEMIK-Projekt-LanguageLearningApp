package com.languageapp.backend.controller;

import com.languageapp.backend.service.CurriculumImportService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/curriculum/import")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class CurriculumImportController {
    private final CurriculumImportService imports;

    @GetMapping("/limits")
    public CurriculumImportService.Limits limits() {
        return imports.limits();
    }

    @PostMapping("/template")
    public java.util.Map<String, Object> template(@RequestBody CurriculumImportService.Request request) {
        return imports.template(request);
    }

    @PostMapping("/preview")
    public CurriculumImportService.Preview preview(@RequestBody CurriculumImportService.Request request,
            Authentication actor) {
        return imports.preview(request, actor.getName());
    }

    @PostMapping("/commit")
    public CurriculumImportService.Preview commit(@RequestBody CurriculumImportService.Commit request,
            Authentication actor) {
        return imports.commit(request, actor.getName());
    }
}

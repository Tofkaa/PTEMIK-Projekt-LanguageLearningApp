package com.languageapp.backend.controller;

import com.languageapp.backend.dto.request.ListQuery;
import com.languageapp.backend.service.UserReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/reports")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminReportController {
    private final UserReportService reports;

    @GetMapping
    public Object list(Principal principal, @RequestParam Map<String, String> params) {
        return reports.adminList(principal.getName(), ListQuery.of(params, "DESC"),
                params.getOrDefault("category", "ALL"));
    }

    @GetMapping("/open-count")
    public Map<String, Long> count(Principal principal) {
        return Map.of("open", reports.openCount(principal.getName()));
    }

    @GetMapping("/{id}")
    public Object detail(Principal principal, @PathVariable UUID id) {
        return reports.adminGet(principal.getName(), id);
    }

    @PutMapping("/{id}")
    public Object update(Principal principal, @PathVariable UUID id, @RequestBody UserReportService.Update request) {
        return reports.update(principal.getName(), id, request);
    }
}

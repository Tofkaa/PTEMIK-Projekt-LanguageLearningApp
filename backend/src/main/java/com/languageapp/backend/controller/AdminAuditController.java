package com.languageapp.backend.controller;

import com.languageapp.backend.dto.response.CursorPage;
import com.languageapp.backend.service.AuditReadService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import java.security.Principal;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/audit")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminAuditController {
    private final AuditReadService audit;

    @GetMapping("/events")
    public CursorPage<JsonNode> events(@RequestParam Map<String, String> params) {
        return audit.events(params);
    }

    @GetMapping("/filter-options")
    public ResponseEntity<AuditReadService.FilterOptions> filterOptions() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(audit.filterOptions());
    }

    @GetMapping("/events/{id}")
    public ResponseEntity<JsonNode> detail(@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(audit.detail(id));
    }

    @GetMapping("/export-access")
    public Map<String, Boolean> exportAccess(Principal principal) {
        return Map.of("allowed", audit.canExport(principal.getName()));
    }

    @PostMapping("/export")
    public ResponseEntity<AuditReadService.Export> export(Principal principal, @RequestParam Map<String, String> params) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"languageapp-audit.json\"")
                .body(audit.export(principal.getName(), params));
    }
}

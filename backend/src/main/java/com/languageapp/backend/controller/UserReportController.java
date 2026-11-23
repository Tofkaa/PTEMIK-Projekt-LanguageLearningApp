package com.languageapp.backend.controller;

import com.languageapp.backend.dto.request.ListQuery;
import com.languageapp.backend.service.UserReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/reports")
@RequiredArgsConstructor
public class UserReportController {
    private final UserReportService reports;

    @GetMapping("/contact")
    public UserReportService.Contact contact() {
        return reports.contact();
    }

    @PostMapping
    public UserReportService.Report create(Principal principal, @RequestBody UserReportService.Create request) {
        return reports.create(principal.getName(), request);
    }

    @GetMapping
    public Object mine(Principal principal, @RequestParam Map<String, String> params) {
        return reports.mine(principal.getName(), ListQuery.of(params, "DESC"));
    }

    @GetMapping("/{id}")
    public Object mine(Principal principal, @PathVariable UUID id) {
        return reports.mine(principal.getName(), id);
    }
}

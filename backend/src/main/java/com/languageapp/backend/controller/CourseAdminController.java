package com.languageapp.backend.controller;

import com.languageapp.backend.dto.request.CourseSettingsRequest;
import com.languageapp.backend.dto.response.CourseAdminResponse;
import com.languageapp.backend.service.CourseAdminService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController @RequestMapping("/api/admin/courses")
@PreAuthorize("hasRole('ADMIN')") @RequiredArgsConstructor
public class CourseAdminController {
    private final CourseAdminService courses;

    @GetMapping("/{id}")
    public CourseAdminResponse get(@PathVariable UUID id) {
        return courses.get(id);
    }

    @PostMapping
    public CourseAdminResponse create(@RequestBody CourseSettingsRequest request,Authentication actor) {
        return courses.create(request,actor.getName());
    }

    @PutMapping("/{id}")
    public CourseAdminResponse update(@PathVariable UUID id,@RequestBody CourseSettingsRequest request,Authentication actor) {
        return courses.update(id,request,actor.getName());
    }

    @PutMapping("/{id}/status")
    public CourseAdminResponse status(@PathVariable UUID id,@RequestBody CourseAdminService.Status request,Authentication actor) {
        return courses.status(id,request,actor.getName());
    }

    @PutMapping("/{id}/default")
    public CourseAdminResponse makeDefault(@PathVariable UUID id,@RequestBody CourseAdminService.Version request,Authentication actor) {
        return courses.makeDefault(id,request,actor.getName());
    }

    @PostMapping("/{id}/dictionary-probe")
    public CourseAdminService.Probe probe(@PathVariable UUID id,@RequestBody CourseAdminService.Version request) {
        return courses.probe(id,request);
    }
}

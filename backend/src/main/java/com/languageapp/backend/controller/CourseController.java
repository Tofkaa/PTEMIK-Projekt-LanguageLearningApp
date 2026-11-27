package com.languageapp.backend.controller;

import com.languageapp.backend.dto.request.ListQuery;
import com.languageapp.backend.dto.response.*;
import com.languageapp.backend.service.ListReadService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.List;

@RestController
@RequestMapping("/api/courses")
@RequiredArgsConstructor
public class CourseController {
    private final ListReadService lists;

    @GetMapping
    public CursorPage<CourseResponse> courses(@RequestParam Map<String, String> params,
            @RequestParam(defaultValue = "false") boolean includeEnrolled,
            org.springframework.security.core.Authentication authentication) {
        return lists.courses(ListQuery.of(params, "ASC"), enrolledEmail(includeEnrolled, authentication),
                params.get("language"));
    }

    @GetMapping("/languages")
    public List<ListReadService.CourseLanguage> languages(@RequestParam(defaultValue = "false") boolean includeEnrolled,
            org.springframework.security.core.Authentication authentication) {
        return lists.courseLanguages(false, enrolledEmail(includeEnrolled, authentication));
    }

    private String enrolledEmail(boolean includeEnrolled, org.springframework.security.core.Authentication authentication) {
        return includeEnrolled && authentication != null && authentication.isAuthenticated()
                &&
                !(authentication instanceof org.springframework.security.authentication.AnonymousAuthenticationToken) ?
                authentication.getName() : null;
    }
}

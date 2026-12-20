package com.languageapp.backend.controller;

import com.languageapp.backend.dto.request.ListQuery;
import com.languageapp.backend.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.*;

@RestController
@RequestMapping("/api/admin/dictionary")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminDictionaryController {
    private final ListReadService lists;
    private final AdminDictionaryStore store;
    private final AdminDictionaryService service;

    @GetMapping
    public Object list(@RequestParam Map<String, String> params) {
        return lists.dictionary(ListQuery.of(params, "ASC"), params.getOrDefault("language", ""));
    }

    @GetMapping("/source-languages")
    public List<String> sourceLanguages() {
        return lists.dictionarySourceLanguages();
    }

    @GetMapping("/{id}")
    public Object get(@PathVariable UUID id, Principal actor) {
        return store.get(id, actor.getName());
    }

    @PutMapping("/{id}")
    public Object save(@PathVariable UUID id, @RequestBody AdminDictionaryStore.Mutation request, Principal actor) {
        return store.save(id, request, actor.getName());
    }

    @PostMapping("/{id}/invalidate")
    public Object invalidate(@PathVariable UUID id, @RequestBody AdminDictionaryStore.Mutation request,
            Principal actor) {
        return store.invalidate(id, request, actor.getName());
    }

    @PostMapping("/{id}/preview")
    public Object preview(@PathVariable UUID id, @RequestBody AdminDictionaryStore.Mutation request, Principal actor) {
        return service.preview(id, request, actor.getName());
    }

    @PostMapping("/{id}/accept")
    public Object accept(@PathVariable UUID id, @RequestBody AdminDictionaryService.Accept request, Principal actor) {
        return service.accept(id, request, actor.getName());
    }

    @GetMapping("/users/{owner}/cards")
    public Object cards(@PathVariable UUID owner, @RequestParam Map<String, String> params) {
        return lists.supportVocabulary(owner, ListQuery.of(params, "ASC"));
    }

    @PutMapping("/users/{owner}/cards/{id}")
    public Object supportSave(@PathVariable UUID owner, @PathVariable UUID id,
            @RequestBody AdminDictionaryStore.Support request, Principal actor) {
        return store.supportSave(owner, id, request, actor.getName());
    }

    @DeleteMapping("/users/{owner}/cards/{id}")
    public void supportDelete(@PathVariable UUID owner, @PathVariable UUID id,
            @RequestBody AdminDictionaryStore.Support request, Principal actor) {
        store.supportDelete(owner, id, request, actor.getName());
    }
}

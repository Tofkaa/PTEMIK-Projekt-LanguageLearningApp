package com.languageapp.backend.controller;

import com.languageapp.backend.service.RewardCatalog.Item;
import com.languageapp.backend.service.RewardCatalogAdmin;
import com.languageapp.backend.service.RewardCatalogAdmin.Availability;
import com.languageapp.backend.service.RewardCatalogAdmin.Details;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/reward-catalog")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class RewardCatalogController {
    private final RewardCatalogAdmin catalog;

    @GetMapping
    public List<Item> list(Authentication authentication) {
        return catalog.list(authentication.getName());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Item create(Authentication authentication, @Valid @RequestBody Details request) {
        return catalog.create(authentication.getName(), request);
    }

    @PutMapping("/{id}")
    public Item update(Authentication authentication, @PathVariable UUID id, @Valid @RequestBody Details request) {
        return catalog.update(authentication.getName(), id, request);
    }

    @PatchMapping("/{id}/availability")
    public Item availability(Authentication authentication, @PathVariable UUID id, @Valid @RequestBody Availability request) {
        return catalog.availability(authentication.getName(), id, request);
    }
}

package com.languageapp.backend.controller;

import com.languageapp.backend.service.RewardCatalog.Appearance;
import com.languageapp.backend.service.RewardShop;
import com.languageapp.backend.service.RewardShop.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/rewards")
@RequiredArgsConstructor
public class RewardShopController {
    private final RewardShop shop;

    public record FrameBatch(@NotNull @Size(max = 100) Set<@NotNull UUID> userIds) { }

    @GetMapping("/shop")
    public Shop shop(Authentication authentication) {
        return shop.shop(authentication.getName());
    }

    @PostMapping("/shop/{id}/purchase")
    public ResponseEntity<PurchaseResult> purchase(Authentication authentication, @PathVariable UUID id,
                                                    @Valid @RequestBody Purchase request) {
        var result = shop.purchase(authentication.getName(), id, request);
        return switch (result.status()) {
            case PRICE_CHANGED, UNAVAILABLE, INSUFFICIENT_BALANCE -> ResponseEntity.status(HttpStatus.CONFLICT).body(result);
            case PURCHASED, ALREADY_OWNED -> ResponseEntity.ok(result);
        };
    }

    @PutMapping("/equipment")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void equip(Authentication authentication, @Valid @RequestBody Equipment request) {
        shop.equip(authentication.getName(), request);
    }

    @GetMapping("/profile")
    public OwnPresentation profile(Authentication authentication) {
        return shop.ownPresentation(authentication.getName());
    }

    @PutMapping("/biography")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void biography(Authentication authentication, @Valid @RequestBody Biography request) {
        shop.updateBiography(authentication.getName(), request);
    }

    @PostMapping("/frames")
    public Map<UUID, Appearance> frames(Authentication authentication, @Valid @RequestBody FrameBatch request) {
        return shop.frames(authentication.getName(), request.userIds());
    }
}

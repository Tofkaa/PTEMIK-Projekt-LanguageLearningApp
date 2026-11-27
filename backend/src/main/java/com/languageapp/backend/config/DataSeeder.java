package com.languageapp.backend.config;

import com.languageapp.backend.service.SeedBootstrap;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

/** Readiness is published only after the checked, resumable bootstrap completes. Errors stop startup. */
@Component
@RequiredArgsConstructor
public class DataSeeder implements CommandLineRunner {
    private final SeedBootstrap bootstrap;
    @Value("${app.bootstrap.seed.enabled:true}")
    private boolean enabled;
    @Value("${app.bootstrap.seed.version:1}")
    private int version;

    @Override
    public void run(String... args) {
        if (enabled) bootstrap.initialize(version);
    }
}

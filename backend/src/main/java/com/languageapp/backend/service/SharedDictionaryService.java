package com.languageapp.backend.service;

import com.languageapp.backend.exception.TranslationUnavailableException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Resolves persistent shared translations without keeping a transaction open
 * during provider I/O. Personal card meanings never enter this shared store.
 * <p>
 * Short store transactions claim leases and publish results. Concurrent callers
 * reuse a completed translation or wait within a bounded interval; a provider
 * failure does not become a usable cached meaning. Lease ownership is checked
 * again when a result is saved, so a late response cannot replace a newer value.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class SharedDictionaryService {
    private final TranslationClient provider;
    private final SharedDictionaryStore store;

    public Map<String, String> cachedAll(String language, List<String> words) {
        return store.cached(language.strip().toLowerCase(Locale.ROOT), words);
    }

    /**
     * Returns shared Hungarian meanings, using original input strings as keys.
     * Cache identity uses the normalized vocabulary key and source language;
     * cached values are reused before any external request is made.
     *
     * @param language source language tag used by the dictionary
     * @param words    source words or phrases within the vocabulary input limit
     * @return meanings for the requested input strings
     * @throws TranslationUnavailableException when resolution fails or times out
     */
    public Map<String, String> translateAll(String language, List<String> words) {
        for (String word : words)
            com.languageapp.backend.validation.AnswerLimits.requireWord(VocabularyWordKey.of(word));
        String source = language.strip().toLowerCase(Locale.ROOT);
        Map<String, String> result = new LinkedHashMap<>();
        Map<String, String> pending = new LinkedHashMap<>();
        for (String original : new LinkedHashSet<>(words)) pending.put(original, VocabularyWordKey.of(original));
        var cached = store.cached(source, List.copyOf(pending.values()));
        for (var item : List.copyOf(pending.entrySet()))
            if (cached.containsKey(item.getValue())) {
                result.put(item.getKey(), cached.get(item.getValue()));
                pending.remove(item.getKey());
            }
        UUID owner = UUID.randomUUID();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!pending.isEmpty()) {
            List<String> owned = new ArrayList<>();
            for (var item : pending.entrySet().stream().limit(4).toList()) {
                var value = store.claim(source, item.getValue(), owner);
                if (value.translation() != null) {
                    result.put(item.getKey(), value.translation());
                    pending.remove(item.getKey());
                } else if (value.owned()) owned.add(item.getValue());
            }
            if (!owned.isEmpty()) {
                try {
                    var values = provider.translateAll(source, owned);
                    for (String word : owned) {
                        String translated = values.get(word);
                        if (translated == null || translated.isBlank() || translated.length() > 200 ||
                                Set.of("Ismeretlen jelentés", "Fordítás nem érhető el").contains(translated))
                            throw new TranslationUnavailableException();
                    }
                    for (var item : List.copyOf(pending.entrySet()))
                        if (owned.contains(item.getValue())) {
                            var saved = store.complete(source, item.getValue(), owner, values.get(item.getValue()));
                            if (saved.translation() == null) throw new TranslationUnavailableException();
                            result.put(item.getKey(), saved.translation());
                            pending.remove(item.getKey());
                        }
                } catch (RuntimeException failure) {
                    for (String word : owned) store.release(source, word, owner);
                    throw failure;
                }
            }
            if (pending.isEmpty()) break;
            if (System.nanoTime() >= deadline) throw new TranslationUnavailableException();
            try {
                Thread.sleep(40);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new TranslationUnavailableException();
            }
        }
        return Map.copyOf(result);
    }
}

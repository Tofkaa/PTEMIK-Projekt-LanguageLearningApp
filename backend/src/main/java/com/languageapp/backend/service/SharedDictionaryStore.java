package com.languageapp.backend.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Short lease transactions only; no connection is retained during provider IO.
 */
@Service
@RequiredArgsConstructor
public class SharedDictionaryStore {
    private final JdbcTemplate jdbc;

    public record Value(UUID id, String translation, long version, boolean owned) {
    }

    @Transactional(readOnly = true, timeout = 5)
    public Map<String, String> cached(String language, List<String> words) {
        Map<String, String> found = new HashMap<>();
        if (words.isEmpty()) return found;
        List<Object> arguments = new ArrayList<>();
        arguments.add(language);
        arguments.addAll(words);
        jdbc.query(
                "select word_key,translation from dictionary_translations where source_language=? and " +
                        "target_language='hu' and translation is not null and not invalidated and word_key in (" +
                        String.join(",", Collections.nCopies(words.size(), "?")) + ")", row -> {
                    found.put(row.getString(1), row.getString(2));
                }, arguments.toArray());
        return Map.copyOf(found);
    }

    @Transactional(timeout = 5)
    public Value claim(String language, String word, UUID owner) {
        jdbc.update(
                "insert into dictionary_translations(translation_id,source_language,target_language,word_key," +
                        "lease_owner,lease_until) values(?,?,'hu',?,?,clock_timestamp()+interval '20 seconds') on " +
                        "conflict(source_language,target_language,word_key) do nothing",
                UUID.randomUUID(), language, word, owner);
        jdbc.update(
                "update dictionary_translations set lease_owner=?,lease_until=clock_timestamp()+interval '20 seconds'" +
                        " where source_language=? and target_language='hu' and word_key=? and translation is null and" +
                        " not invalidated and (lease_until is null or lease_until<clock_timestamp())",
                owner, language, word);
        return read(language, word, owner);
    }

    @Transactional(timeout = 5)
    public Value complete(String language, String word, UUID owner, String translation) {
        jdbc.update(
                "update dictionary_translations set translation=?,origin='API',provider=?," +
                        "translation_version=translation_version+1,updated_at=clock_timestamp(),lease_owner=null," +
                        "lease_until=null where source_language=? and target_language='hu' and word_key=? and " +
                        "lease_owner=? and translation is null and not invalidated",
                translation, TranslationClient.PROVIDER, language, word, owner);
        return read(language, word, owner);
    }

    @Transactional(timeout = 5)
    public void release(String language, String word, UUID owner) {
        jdbc.update(
                "update dictionary_translations set lease_owner=null,lease_until=null where source_language=? and " +
                        "target_language='hu' and word_key=? and lease_owner=? and translation is null",
                language, word, owner);
    }

    private Value read(String language, String word, UUID owner) {
        return jdbc.queryForObject(
                "select translation_id,translation,translation_version,lease_owner,invalidated from " +
                        "dictionary_translations where source_language=? and target_language='hu' and word_key=?",
                (r, n) -> {
                    if (r.getBoolean(5)) throw new com.languageapp.backend.exception.BadRequestException(
                            "Ez a közös fordítás felülvizsgálat alatt áll. Saját jelentést továbbra is megadhatsz.");
                    return new Value(r.getObject(1, UUID.class), r.getString(2), r.getLong(3),
                            owner.equals(r.getObject(4, UUID.class)));
                }, language, word);
    }
}

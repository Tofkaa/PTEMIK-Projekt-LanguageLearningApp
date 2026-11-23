package com.languageapp.backend.service;

import com.languageapp.backend.exception.ConflictException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.util.UUID;

/**
 * Provider previews are outside all database transactions and never replace the stored translation.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class AdminDictionaryService {
    private final AdminDictionaryStore store;
    private final TranslationClient provider;
    private final DictionaryPreviewTokens tokens;

    public record Preview(String translation, String previewToken, String provider) {
    }

    public record Accept(String previewToken, String reason) {
    }

    public Preview preview(UUID id, AdminDictionaryStore.Mutation request, String actor) {
        String reason = AdminDictionaryStore.reason(request.reason());
        var previous = store.get(id, actor);
        if (previous.version() != request.version())
            throw new ConflictException("A fordítás megváltozott. Töltsd újra.");
        String translation = AdminDictionaryStore.meaning(
                provider.translateFresh(previous.sourceLanguage(), previous.word()));
        store.previewed(id, request.version(), translation, reason, actor);
        return new Preview(translation,
                tokens.issue(store.actor(actor).getUserId(), id, request.version(), translation),
                TranslationClient.PROVIDER);
    }

    public AdminDictionaryStore.Translation accept(UUID id, Accept request, String actor) {
        var proposal = tokens.verify(request.previewToken(), store.actor(actor).getUserId(), id);
        return store.save(id,
                new AdminDictionaryStore.Mutation(proposal.version(), proposal.translation(), request.reason()), actor,
                proposal.provider());
    }
}

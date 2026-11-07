package com.languageapp.backend.service;

import com.languageapp.backend.exception.TranslationUnavailableException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Persistent public translations only. Personal cards are never promoted into the shared store. */
@Service @RequiredArgsConstructor
@Transactional(propagation=Propagation.NEVER)
public class SharedDictionaryService {
    private final TranslationClient provider;
    private final SharedDictionaryStore store;
    public Map<String,String> cachedAll(String language,List<String> words) {return store.cached(language.strip().toLowerCase(Locale.ROOT),words);}
    public Map<String,String> translateAll(String language,List<String> words) {
        for(String word:words)com.languageapp.backend.validation.AnswerLimits.requireWord(VocabularyWordKey.of(word));
        String source=language.strip().toLowerCase(Locale.ROOT);
        Map<String,String> result=new LinkedHashMap<>();
        Map<String,String> pending=new LinkedHashMap<>();
        for(String original:new LinkedHashSet<>(words))pending.put(original,VocabularyWordKey.of(original));
        var cached=store.cached(source,List.copyOf(pending.values()));
        for(var item:List.copyOf(pending.entrySet()))if(cached.containsKey(item.getValue())){result.put(item.getKey(),cached.get(item.getValue()));pending.remove(item.getKey());}
        UUID owner=UUID.randomUUID();long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(!pending.isEmpty()) {
            List<String> owned=new ArrayList<>();
            for(var item:pending.entrySet().stream().limit(4).toList()) {
                var value=store.claim(source,item.getValue(),owner);
                if(value.translation()!=null){result.put(item.getKey(),value.translation());pending.remove(item.getKey());}
                else if(value.owned())owned.add(item.getValue());
            }
            if(!owned.isEmpty()) {
                try {
                    var values=provider.translateAll(source,owned);
                    for(String word:owned) {
                        String translated=values.get(word);
                        if(translated==null || translated.isBlank() || translated.length()>200 || Set.of("Ismeretlen jelentés","Fordítás nem érhető el").contains(translated))throw new TranslationUnavailableException();
                    }
                    for(var item:List.copyOf(pending.entrySet()))if(owned.contains(item.getValue())) {
                        var saved=store.complete(source,item.getValue(),owner,values.get(item.getValue()));
                        if(saved.translation()==null)throw new TranslationUnavailableException();
                        result.put(item.getKey(),saved.translation());pending.remove(item.getKey());
                    }
                } catch(RuntimeException failure){for(String word:owned)store.release(source,word,owner);throw failure;}
            }
            if(pending.isEmpty())break;
            if(System.nanoTime()>=deadline)throw new TranslationUnavailableException();
            try{Thread.sleep(40);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new TranslationUnavailableException();}
        }
        return Map.copyOf(result);
    }
}

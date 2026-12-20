package com.languageapp.backend.service;

import java.text.Normalizer;
import java.util.Locale;

/** Stable lookup keys; the PostgreSQL expression index also checks historical spellings. */
final class VocabularyWordKey {
    private VocabularyWordKey() { }
    static String of(String word) {return Normalizer.normalize(word.trim().toLowerCase(Locale.ROOT),Normalizer.Form.NFC);}
}

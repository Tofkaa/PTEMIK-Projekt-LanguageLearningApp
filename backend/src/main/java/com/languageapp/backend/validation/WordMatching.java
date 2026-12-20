package com.languageapp.backend.validation;

import com.languageapp.backend.exception.BadRequestException;
import java.util.*;
import java.util.stream.Collectors;

/** Shared format and rules for authored and generated word matching exercises. */
public final class WordMatching {
    public static final String TYPE = "WORD_MATCHING";
    public static final String QUESTION = "Párosítsd az idegen szavakat a magyar jelentésükkel!";
    public static final int MIN_PAIRS = 4;
    private static final int MAX_PAIRS = 20;

    private WordMatching() { }

    public record Labels(String word, String meaning) { }
    public record Card(String id, String text) { }
    public record Board(List<Card> words, List<Card> meanings, String wordLang) { }
    public record Definition(Board board, Map<String, String> key) { }
    public record Move(long revision, String wordId, String meaningId) { }
    public record Progress(long revision, Map<String, String> pairs, String activeWord, int misses,
                           Set<String> rejected, boolean failed) {
        public static Progress empty() {
            return new Progress(0, Map.of(), null, 0, Set.of(), false);
        }
    }
    public record Status(Progress progress, int errorsAllowed, boolean finished, boolean correct) { }

    public static List<Labels> authored(Object value) {
        if (!(value instanceof List<?> rows) || rows.size() < MIN_PAIRS || rows.size() > MAX_PAIRS)
            throw new BadRequestException("A correctAnswer.pairs listában 4–20 szópár szükséges.");
        var pairs = new ArrayList<Labels>();
        var words = new HashSet<String>();
        var meanings = new HashSet<String>();
        for (Object item : rows) {
            if (!(item instanceof Map<?, ?> row)) throw invalid();
            String word = label(row.get("word"));
            String meaning = label(row.get("meaning"));
            if (!words.add(normalizeLabel(word)) || !meanings.add(normalizeLabel(meaning)))
                throw new BadRequestException("A szópárosító két oldalán egyedi feliratok szükségesek.");
            pairs.add(new Labels(word, meaning));
        }
        return pairs;
    }

    private static String label(Object value) {
        if (!(value instanceof String text) || text.isBlank() || text.length() > 250
                || normalizeLabel(text).isEmpty()) throw invalid();
        CourseSettingsRules.requireLatin(text);
        return text.strip();
    }

    public static String normalizeLabel(String text) {
        return AnswerText.normalize(text);
    }

    public static Definition create(List<Labels> labels, String wordLang) {
        var words = new ArrayList<Card>();
        var meanings = new ArrayList<Card>();
        var key = new LinkedHashMap<String, String>();
        for (Labels pair : labels) {
            var word = new Card(UUID.randomUUID().toString(), pair.word());
            var meaning = new Card(UUID.randomUUID().toString(), pair.meaning());
            words.add(word);
            meanings.add(meaning);
            key.put(word.id(), meaning.id());
        }
        Collections.shuffle(words);
        Collections.shuffle(meanings);
        return new Definition(new Board(words, meanings, wordLang), key);
    }

    public static String encode(Map<String, String> pairs) {
        return pairs.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(entry -> entry.getKey() + ":" + entry.getValue()).collect(Collectors.joining(","));
    }

    public static Map<String, String> decode(String answer) {
        if (answer.isEmpty()) return Map.of();
        var pairs = new LinkedHashMap<String, String>();
        var meanings = new HashSet<String>();
        for (String item : answer.split(",", -1)) {
            String[] ids = item.split(":", -1);
            if (ids.length != 2 || ids[0].isBlank() || ids[1].isBlank()
                    || pairs.putIfAbsent(ids[0], ids[1]) != null || !meanings.add(ids[1])) throw invalid();
        }
        return pairs;
    }

    public static boolean correct(String answer, Map<String, String> key) {
        try {
            return key.equals(decode(answer));
        } catch (BadRequestException malformed) {
            return false;
        }
    }

    public static Map<String, String> key(Map<String, Object> solution) {
        if (solution == null || !(solution.get("key") instanceof Map<?, ?> raw)) throw invalid();
        var key = new LinkedHashMap<String, String>();
        raw.forEach((word, meaning) -> key.put((String) word, (String) meaning));
        return key;
    }

    public static String describe(Object board, String answer) {
        try {
            Map<String, String> pairs = decode(answer);
            var words = board instanceof Board typed ? labels(typed.words()) : labels((List<?>) ((Map<?, ?>) board).get("words"));
            var meanings = board instanceof Board typed ? labels(typed.meanings()) : labels((List<?>) ((Map<?, ?>) board).get("meanings"));
            return pairs.entrySet().stream().filter(pair -> words.containsKey(pair.getKey()) && meanings.containsKey(pair.getValue()))
                    .map(pair -> words.get(pair.getKey()) + " – " + meanings.get(pair.getValue())).collect(Collectors.joining(", "));
        } catch (BadRequestException malformed) {
            return "";
        }
    }

    private static Map<String, String> labels(List<?> cards) {
        var labels = new HashMap<String, String>();
        for (Object item : cards) {
            if (item instanceof Card card) labels.put(card.id(), card.text());
            else if (item instanceof Map<?, ?> card) labels.put((String) card.get("id"), (String) card.get("text"));
        }
        return labels;
    }

    public static Status status(Map<String, String> key, Progress saved) {
        Progress progress = saved == null ? Progress.empty() : saved;
        int remaining = key.size() - progress.pairs().size();
        return new Status(progress, Math.clamp(remaining - 2, 0, 2),
                remaining == 0 || progress.failed(), remaining == 0);
    }

    public static Status move(Map<String, String> key, Progress saved, Move move) {
        Status status = status(key, saved);
        Progress current = status.progress();
        // A replay or an outdated tab receives the committed state without spending another try.
        if (move.revision() < current.revision() || status.finished()) return status;
        if (move.revision() != current.revision() || move.wordId() == null || move.meaningId() == null
                || !key.containsKey(move.wordId()) || !key.containsValue(move.meaningId())
                || current.pairs().containsKey(move.wordId()) || current.pairs().containsValue(move.meaningId())
                || current.activeWord() != null && !current.activeWord().equals(move.wordId())) throw invalid();
        if (key.get(move.wordId()).equals(move.meaningId())) {
            var pairs = new LinkedHashMap<>(current.pairs());
            pairs.put(move.wordId(), move.meaningId());
            return status(key, new Progress(current.revision() + 1, pairs, null, 0, Set.of(), false));
        }
        if (current.rejected().contains(move.meaningId())) return status;
        var rejected = new LinkedHashSet<>(current.rejected());
        rejected.add(move.meaningId());
        int misses = current.misses() + 1;
        return status(key, new Progress(current.revision() + 1, current.pairs(), move.wordId(), misses,
                rejected, misses > status.errorsAllowed()));
    }

    public static BadRequestException invalid() {
        return new BadRequestException("Érvénytelen szópárosítás vagy kiosztás.");
    }
}

package com.languageapp.backend.service;

import com.languageapp.backend.exception.TranslationUnavailableException;
import com.languageapp.backend.exception.TooManyRequestsException;
import com.languageapp.backend.security.RequestBudgetStore;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.Flow;

/**
 * Bounded per-instance outbound work; only public provider translations are cached, never user data.
 */
@Component
public class TranslationClient {
    static final String PROVIDER = "GOOGLE_TRANSLATE";
    static final String ENDPOINT = "https://translation.googleapis.com/language/translate/v2";
    private static final RequestBudgetStore.Budget GOOGLE_CHARACTER_BUDGET =
            RequestBudgetStore.budget("translation-characters", "global", PROVIDER, 14_000, 86_400);
    private static final int PARALLELISM = 4;
    private static final int CACHE_LIMIT = 512;
    private static final int MAX_BODY = 64 * 1024;
    private final Clock clock;
    private final RequestBudgetStore budgets;
    private final URI endpoint;
    private final String apiKey;
    private final int timeoutMillis;
    private final HttpClient http;
    private final TranslationPayloadReader json;
    private final TranslationAudit audit;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(
            PARALLELISM,
            PARALLELISM,
            30,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(4),
            task -> {
                Thread thread = new Thread(task, "dictionary-translation");
                thread.setDaemon(true);
                return thread;
            },
            new ThreadPoolExecutor.AbortPolicy()
    );
    private final Map<Key, CompletableFuture<String>> flights = new HashMap<>();
    private final LinkedHashMap<Key, Cached> cache = new LinkedHashMap<>(16, 0.75f, true);
    private final Object gate = new Object();
    private Instant quotaStart;
    private int requests;

    private record Key(String language, String word, UUID freshRequest) {
        Key(String language, String word) {
            this(language, word, null);
        }
    }

    private record Cached(String translation, Instant expiresAt) {
    }

    @org.springframework.beans.factory.annotation.Autowired
    public TranslationClient(Clock clock, @Value("${app.translation.google-api-key:}") String apiKey,
            @Value("${app.translation.timeout-ms:4000}") int timeoutMillis, RequestBudgetStore budgets,
            TranslationPayloadReader json, TranslationAudit audit,
            @org.springframework.beans.factory.annotation.Qualifier("translationHttpClient") HttpClient http) {
        this(clock, URI.create(ENDPOINT), apiKey, timeoutMillis, budgets, json, http, audit);
    }

    TranslationClient(Clock clock, URI endpoint, String apiKey, int timeoutMillis, RequestBudgetStore budgets,
            TranslationPayloadReader json, HttpClient http, TranslationAudit audit) {
        this.clock = clock;
        this.endpoint = endpoint;
        this.apiKey = apiKey.strip();
        this.budgets = budgets;
        this.json = json;
        this.http = http;
        this.audit = audit;
        if (timeoutMillis < 100 || timeoutMillis > 10000)
            throw new IllegalArgumentException("Invalid dictionary timeout");
        this.timeoutMillis = timeoutMillis;
    }

    /**
     * All-or-nothing result, bounded wait and a sliding window of at most four pending words per request.
     */
    public Map<String, String> translateAll(String language, List<String> words) {
        return translateAll(language, words, false);
    }

    /**
     * Explicit admin preview: bypass instance cache and older in-flight work, retain all outbound limits.
     */
    public String translateFresh(String language, String word) {
        return translateAll(language, List.of(word), true).get(word);
    }

    private Map<String, String> translateAll(String language, List<String> words, boolean fresh) {
        if (words.isEmpty()) return Map.of();
        if (apiKey.isEmpty()) throw new TranslationUnavailableException();
        var origin = audit.capture();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        Iterator<String> next = new LinkedHashSet<>(words).iterator();
        Map<String, CompletableFuture<String>> pending = new LinkedHashMap<>();
        Map<String, String> result = new LinkedHashMap<>();
        while (next.hasNext() || !pending.isEmpty()) {
            while (next.hasNext() && pending.size() < PARALLELISM) {
                String word = next.next();
                pending.put(word, start(new Key(language, word, fresh ? UUID.randomUUID() : null), origin));
            }
            var first = pending.entrySet().iterator().next();
            try {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) throw new TimeoutException();
                result.put(first.getKey(), first.getValue().get(remaining, TimeUnit.NANOSECONDS));
                pending.remove(first.getKey());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new TranslationUnavailableException();
            } catch (ExecutionException rejected) {
                if (rejected.getCause() instanceof TooManyRequestsException limited) throw limited;
                throw new TranslationUnavailableException();
            } catch (TimeoutException rejected) {
                throw new TranslationUnavailableException();
            }
        }
        return Map.copyOf(result);
    }

    private CompletableFuture<String> start(Key key, TranslationAudit.Origin origin) {
        synchronized (gate) {
            Instant now = clock.instant();
            Cached hit = cache.get(key);
            if (hit != null && now.isBefore(hit.expiresAt()))
                return CompletableFuture.completedFuture(hit.translation());
            cache.remove(key);
            var existing = flights.get(key);
            if (existing != null) return existing;
            if (quotaStart == null || !now.isBefore(quotaStart.plusSeconds(60))) {
                quotaStart = now;
                requests = 0;
            }
            if (requests >= 120) throw new TooManyRequestsException(
                    Math.max(1, Duration.between(now, quotaStart.plusSeconds(60)).toSeconds() + 1));
            var promise = new CompletableFuture<String>();
            flights.put(key, promise);
            try {
                workers.execute(() -> {
                    try {
                        // Reserve shared quota before the HTTP call. Cache hits and joined requests reuse earlier work.
                        try {
                            budgets.check(List.of(RequestBudgetStore.budget("translation-provider", "global",
                                    endpoint.getHost(), 120, 60)));
                            budgets.checkWeighted(GOOGLE_CHARACTER_BUDGET,
                                    key.word().codePointCount(0, key.word().length()));
                        } catch (TooManyRequestsException limited) {
                            audit.denied(origin, key.language(), List.of(key.word()), "PROVIDER_QUOTA");
                            throw limited;
                        }
                        String translation = fetch(key, origin);
                        synchronized (gate) {
                            if (key.freshRequest() == null)
                                cache.put(key, new Cached(translation, clock.instant().plusSeconds(600)));
                            while (cache.size() > CACHE_LIMIT) cache.remove(cache.keySet().iterator().next());
                        }
                        promise.complete(translation);
                    } catch (RuntimeException rejected) {
                        // Completing wakes callers immediately: remove the failed flight before they can retry.
                        // The finally compare-remove must not remove a replacement flight created by that retry.
                        synchronized (gate) {
                            flights.remove(key, promise);
                        }
                        promise.completeExceptionally(rejected instanceof TooManyRequestsException ? rejected :
                                new TranslationUnavailableException());
                    } finally {
                        synchronized (gate) {
                            flights.remove(key, promise);
                        }
                    }
                });
                requests++;
            } catch (RejectedExecutionException busy) {
                flights.remove(key, promise);
                throw new TranslationUnavailableException();
            }
            return promise;
        }
    }

    private String fetch(Key key, TranslationAudit.Origin origin) {
        byte[] payload = json.write(
                Map.of("q", key.word(), "source", key.language(), "target", "hu", "format", "text"));
        var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofMillis(timeoutMillis))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("X-Goog-Api-Key", apiKey)
                .POST(HttpRequest.BodyPublishers.ofByteArray(payload)).build();
        Instant startedAt = clock.instant();
        var response = http.sendAsync(request, info -> new LimitedBody());
        boolean succeeded = false;
        try {
            var received = response.get(timeoutMillis, TimeUnit.MILLISECONDS);
            if (received.statusCode() != 200) throw new TranslationUnavailableException();
            var root = json.read(received.body());
            var translations = root.path("data").path("translations");
            var value = translations.path(0).path("translatedText");
            if (!translations.isArray() || translations.size() != 1 || !value.isTextual())
                throw new TranslationUnavailableException();
            String text = value.asText().trim();
            if (text.isBlank() || text.length() > 200 || text.codePoints().anyMatch(Character::isISOControl))
                throw new TranslationUnavailableException();
            succeeded = true;
            return text;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new TranslationUnavailableException();
        } catch (Exception rejected) {
            throw new TranslationUnavailableException();
        } finally {
            if (!response.isDone()) response.cancel(true);
            audit.attempted(origin, key.language(), key.word(), startedAt, succeeded);
        }
    }

    /**
     * Cancel oversized responses before buffering them; no provider body/URL is logged.
     */
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private Flow.Subscription subscription;

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (var buffer : buffers) {
                if (buffer.remaining() > MAX_BODY - bytes.size()) {
                    subscription.cancel();
                    result.completeExceptionally(new TranslationUnavailableException());
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }

        @Override
        public void onError(Throwable error) {
            result.completeExceptionally(new TranslationUnavailableException());
        }

        @Override
        public void onComplete() {
            result.complete(bytes.toByteArray());
        }
    }

    @PreDestroy
    public void close() {
        workers.shutdownNow();
    }
}

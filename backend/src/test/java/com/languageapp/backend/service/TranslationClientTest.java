package com.languageapp.backend.service;

import com.languageapp.backend.exception.TranslationUnavailableException;
import com.languageapp.backend.exception.TooManyRequestsException;
import com.languageapp.backend.security.RequestBudgetStore;

import static org.mockito.Mockito.*;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static org.junit.jupiter.api.Assertions.*;

class TranslationClientTest {
    HttpServer server;
    ExecutorService providerThreads;
    TranslationClient client;
    java.net.http.HttpClient http;
    TranslationPayloadReader reader = new TranslationPayloadReader(
            tools.jackson.databind.json.JsonMapper.builder().build());
    RequestBudgetStore budgets = mock(RequestBudgetStore.class);
    TranslationAudit audit = mock(TranslationAudit.class);
    AtomicInteger calls = new AtomicInteger(), active = new AtomicInteger(), maximum = new AtomicInteger();
    AtomicReference<String> body = new AtomicReference<>(translation("alma"));
    AtomicInteger status = new AtomicInteger(200);
    AtomicReference<String> query = new AtomicReference<>();
    AtomicReference<byte[]> requestBody = new AtomicReference<>();
    AtomicReference<String> method = new AtomicReference<>(), apiKey = new AtomicReference<>();
    volatile long delay;

    @BeforeEach
    void setup() throws Exception {
        http = new com.languageapp.backend.config.OutboundClients().translationHttpClient();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        providerThreads = Executors.newFixedThreadPool(8);
        server.setExecutor(providerThreads);
        server.createContext("/get", exchange -> {
            query.set(exchange.getRequestURI().getRawQuery());
            method.set(exchange.getRequestMethod());
            apiKey.set(exchange.getRequestHeaders().getFirst("X-Goog-Api-Key"));
            requestBody.set(exchange.getRequestBody().readAllBytes());
            calls.incrementAndGet();
            int now = active.incrementAndGet();
            maximum.accumulateAndGet(now, Math::max);
            try {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                byte[] bytes = body.get().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status.get(), bytes.length);
                exchange.getResponseBody().write(bytes);
            } catch (java.io.IOException cancelled) {/* Expected cancellation by bounded clients. */} finally {
                active.decrementAndGet();
                exchange.close();
            }
        });
        server.start();
        client = newClient(Clock.systemUTC(), "test-key", 500);
    }

    private TranslationClient newClient(Clock clock, String key, int timeout) {
        URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/get");
        return new TranslationClient(clock, endpoint, key, timeout, budgets, reader, http, audit);
    }

    private static String translation(String value) {
        return "{\"data\":{\"translations\":[{\"translatedText\":\"" + value + "\"}]}}";
    }

    @AfterEach
    void stop() {
        client.close();
        http.close();
        server.stop(0);
        providerThreads.shutdownNow();
    }

    @Test
    void auditsOnlyProviderAttemptsAndKeepsTheirOriginalCallerAndResult() {
        var origin = new TranslationAudit.Origin(UUID.randomUUID(), "PERSONAL_CARD", "network", "request");
        when(audit.capture()).thenReturn(origin);
        assertEquals("alma", client.translateAll("en", List.of("apple")).get("apple"));
        assertEquals("alma", client.translateAll("en", List.of("apple")).get("apple"));
        verify(audit).attempted(eq(origin), eq("en"), eq("apple"), any(Instant.class), eq(true));

        status.set(503);
        assertThrows(TranslationUnavailableException.class, () -> client.translateAll("en", List.of("pear")));
        verify(audit).attempted(eq(origin), eq("en"), eq("pear"), any(Instant.class), eq(false));
        assertEquals(2, calls.get());
    }

    @Test
    void successfulPublicTranslationsAreCachedAndDeduplicated() {
        assertEquals("alma", client.translateAll("en", List.of("apple", "apple")).get("apple"));
        assertEquals("alma", client.translateAll("en", List.of("apple")).get("apple"));
        assertEquals(1, calls.get());
        verify(budgets, times(1)).check(anyList());
        client.translateAll("de", List.of("apple"));
        assertEquals(2, calls.get());
    }

    @Test
    void explicitPreviewBypassesCacheWithoutReplacingItBeforeAdminAcceptance() {
        assertEquals("alma", client.translateAll("en", List.of("apple")).get("apple"));
        body.set(translation("javított alma"));
        assertEquals("javított alma", client.translateFresh("en", "apple"));
        assertEquals(2, calls.get());
        assertEquals("alma", client.translateAll("en", List.of("apple")).get("apple"));
        assertEquals(2, calls.get());
        verify(budgets, times(2)).check(anyList());
    }

    @Test
    void sharedProviderQuotaRejectsBeforeHttpAndPropagatesRetryAfter() {
        doThrow(new TooManyRequestsException(7)).when(budgets).check(anyList());
        var rejected = assertThrows(TooManyRequestsException.class, () -> client.translateAll("en", List.of("apple")));
        assertEquals(7, rejected.retryAfterSeconds());
        assertEquals(0, calls.get());
    }

    @Test
    void characterBudgetCountsUnicodeAndBlocksNewCallsWhileCachedMeaningsStillWork() {
        String word = "ő \uD83D\uDE42";
        assertEquals("alma", client.translateAll("en", List.of(word)).get(word));
        verify(budgets).checkWeighted(any(), eq(3));
        doThrow(new TooManyRequestsException(17)).when(budgets).checkWeighted(any(), anyInt());

        assertEquals("alma", client.translateAll("en", List.of(word)).get(word));
        var rejected = assertThrows(TooManyRequestsException.class, () -> client.translateFresh("en", word));
        assertEquals(17, rejected.retryAfterSeconds());
        assertEquals(1, calls.get());
    }

    @Test
    void parallelIdenticalLookupsShareOneProviderRequest() throws Exception {
        delay = 150;
        var pool = Executors.newFixedThreadPool(8);
        var go = new CountDownLatch(1);
        try {
            var futures = new ArrayList<Future<String>>();
            for (int n = 0; n < 8; n++)
                futures.add(pool.submit(() -> {
                    go.await();
                    return client.translateAll("en", List.of("apple")).get("apple");
                }));
            go.countDown();
            for (var future : futures) assertEquals("alma", future.get(3, TimeUnit.SECONDS));
            assertEquals(1, calls.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void batchTranslatesConcurrentlyButNeverExceedsFourProviderCalls() {
        delay = 40;
        var words = List.of("one", "two", "three", "four", "five", "six", "seven", "eight");
        assertEquals(8, client.translateAll("en", words).size());
        assertEquals(8, calls.get());
        assertTrue(maximum.get() <= 4);
        assertTrue(maximum.get() > 1);
    }

    @Test
    void slowProviderHasABoundedDeadlineAndCanBeRetried() throws Exception {
        delay = 1000;
        long started = System.nanoTime();
        assertThrows(TranslationUnavailableException.class, () -> client.translateAll("en", List.of("apple")));
        assertTrue(Duration.ofNanos(System.nanoTime() - started).toMillis() < 1800);
        Thread.sleep(100);
        delay = 0;
        assertEquals("alma", client.translateAll("en", List.of("apple")).get("apple"));
    }

    @Test
    void oversizedMalformedAndErrorResponsesAreNeverCachedAsMeanings() {
        for (String invalid : List.of("x".repeat(70000), "{bad", "{\"error\":{\"code\":403}}",
                "{\"data\":{\"translations\":[]}}", translation("x".repeat(201)))) {
            body.set(invalid);
            assertThrows(TranslationUnavailableException.class,
                    () -> client.translateAll("en", List.of(UUID.randomUUID().toString())));
        }
    }

    @Test
    void providerHttpErrorsDoNotBecomeMeaningsAndPartialBatchesFail() {
        status.set(503);
        assertThrows(TranslationUnavailableException.class, () -> client.translateAll("en", List.of("one", "two")));
        status.set(200);
        assertEquals("alma", client.translateAll("en", List.of("one")).get("one"));
    }

    @Test
    void providerNestingBudgetDoesNotRelaxOrMutateTheApplicationMapper() {
        String nested = "[".repeat(40) + "0" + "]".repeat(40);
        var mapper = tools.jackson.databind.json.JsonMapper.builder().build();
        assertDoesNotThrow(() -> mapper.readTree(nested));
        var bounded = new TranslationPayloadReader(mapper);
        assertThrows(tools.jackson.core.JacksonException.class,
                () -> bounded.read(nested.getBytes(StandardCharsets.UTF_8)));
        assertDoesNotThrow(() -> mapper.readTree(nested));
    }

    @Test
    void immediateRetryAfterFailedFlightStartsFreshProviderWork() {
        for (int n = 0; n < 20; n++) {
            String word = "retry" + n;
            status.set(503);
            assertThrows(TranslationUnavailableException.class, () -> client.translateAll("en", List.of(word)));
            status.set(200);
            assertEquals("alma", client.translateAll("en", List.of(word)).get(word));
        }
        assertEquals(40, calls.get());
    }

    @Test
    void wordAndLanguageParametersAreEncodedAsValues() {
        client.translateAll("en", List.of("c++ & apple?"));
        var payload = reader.read(requestBody.get());
        assertEquals("POST", method.get());
        assertEquals("test-key", apiKey.get());
        assertNull(query.get());
        assertEquals("c++ & apple?", payload.path("q").asText());
        assertEquals("en", payload.path("source").asText());
        assertEquals("hu", payload.path("target").asText());
        assertEquals("text", payload.path("format").asText());
    }

    @Test
    void missingKeySkipsProviderAndQuota() {
        client.close();
        client = newClient(Clock.systemUTC(), "", 500);
        assertThrows(TranslationUnavailableException.class, () -> client.translateFresh("en", "apple"));
        assertEquals(0, calls.get());
        verifyNoInteractions(budgets);
    }

    @Test
    void excessConcurrentRequestsAreRejectedWithoutUnboundedProviderWork() throws Exception {
        delay = 300;
        var pool = Executors.newFixedThreadPool(24);
        var go = new CountDownLatch(1);
        try {
            var futures = new ArrayList<Future<Boolean>>();
            for (int n = 0; n < 24; n++) {
                String word = "word" + n;
                futures.add(pool.submit(() -> {
                    go.await();
                    try {
                        client.translateAll("en", List.of(word));
                        return true;
                    } catch (TranslationUnavailableException busy) {
                        return false;
                    }
                }));
            }
            go.countDown();
            int failed = 0;
            for (var future : futures) if (!future.get(5, TimeUnit.SECONDS)) failed++;
            assertTrue(failed > 0);
            assertTrue(maximum.get() <= 4);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void cacheExpiryAndProviderQuotaAreBounded() {
        client.close();
        var instant = new AtomicReference<>(Instant.parse("2026-10-28T10:00:00Z"));
        Clock mutable = new Clock() {
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            public Clock withZone(ZoneId zone) {
                return this;
            }

            public Instant instant() {
                return instant.get();
            }
        };
        client = newClient(mutable, "test-key", 2000);
        for (int n = 0; n < 120; n++) client.translateAll("en", List.of("word" + n));
        assertThrows(TooManyRequestsException.class, () -> client.translateAll("en", List.of("over-quota")));
        client.translateAll("en", List.of("word0"));
        assertEquals(120, calls.get());
        instant.set(instant.get().plusSeconds(601));
        client.translateAll("en", List.of("word0"));
        assertEquals(121, calls.get());
    }
}

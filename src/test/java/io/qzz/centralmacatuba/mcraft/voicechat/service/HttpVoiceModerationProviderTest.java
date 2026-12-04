package io.qzz.centralmacatuba.mcraft.voicechat.service;

import org.junit.jupiter.api.Test;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import static org.junit.jupiter.api.Assertions.*;

class HttpVoiceModerationProviderTest {
    @Test
    void rejectsNonHttpsEndpoint() {
        assertThrows(IllegalArgumentException.class, () -> new HttpVoiceModerationProvider(
                URI.create("http://backend.example/moderation"), "secret", Duration.ofSeconds(5)));
    }

    @Test
    void rejectsEndpointWithUserInformation() {
        assertThrows(IllegalArgumentException.class, () -> new HttpVoiceModerationProvider(
                URI.create("https://" + "fixture-user" + ":" + "fixture-password" + "@backend.example/moderation"),
                "secret", Duration.ofSeconds(5)));
    }

    @Test
    void rejectsBlankBearerToken() {
        assertThrows(IllegalArgumentException.class, () -> new HttpVoiceModerationProvider(
                URI.create("https://backend.example/moderation"), " ", Duration.ofSeconds(5)));
    }

    @Test
    void rejectsBearerTokensWithHeaderControlCharactersWithoutEchoingThem() {
        String invalid = "secret\r\nInjected: value";
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> new HttpVoiceModerationProvider(
                        URI.create("https://backend.example/moderation"), invalid, Duration.ofSeconds(5)));
        assertFalse(error.getMessage().contains("secret"));
        assertFalse(error.getMessage().contains("Injected"));
    }

    @Test
    void acceptsRfc6750BearerTokenCharacters() {
        assertDoesNotThrow(() -> new HttpVoiceModerationProvider(
                URI.create("https://backend.example/moderation"), "abc-._~+/==", Duration.ofSeconds(5)));
    }

    @Test
    void rejectsNonPositiveTimeout() {
        assertThrows(IllegalArgumentException.class, () -> new HttpVoiceModerationProvider(
                URI.create("https://backend.example/moderation"), "secret", Duration.ZERO));
    }

    @Test
    void rejectsMissingOrMalformedModerationScopeBeforeSendingHttpRequest() {
        StubHttpClient client = new StubHttpClient(204, null);
        HttpVoiceModerationProvider provider = new HttpVoiceModerationProvider(
                URI.create("https://backend.example/moderation"), "secret", Duration.ofSeconds(2), client);
        UUID playerId = UUID.randomUUID();

        assertThrows(CompletionException.class,
                () -> provider.setMuted(null, "server", "room", true, 1L, UUID.randomUUID()).join());
        assertThrows(CompletionException.class,
                () -> provider.setMuted(playerId, " ", "room", true, 1L, UUID.randomUUID()).join());
        assertThrows(CompletionException.class,
                () -> provider.setMuted(playerId, "server", "room\\ninvalid", true, 1L, UUID.randomUUID()).join());
        assertThrows(CompletionException.class,
                () -> provider.setMuted(playerId, "s".repeat(129), "room", true, 1L, UUID.randomUUID()).join());
        assertEquals(0, client.callCount(), "Invalid identifiers must be rejected before HTTP dispatch.");
    }

    @Test
    void sendsAuthenticatedModerationRequestAndAcceptsSuccessfulResponse() {
        StubHttpClient client = new StubHttpClient(204, null);
        HttpVoiceModerationProvider provider = new HttpVoiceModerationProvider(
                URI.create("https://backend.example/moderation"), "backend-secret",
                Duration.ofSeconds(4), client);
        UUID playerId = UUID.randomUUID();

        assertDoesNotThrow(() -> provider.setMuted(playerId, "survival-1", "survival", true, 1L, UUID.fromString("11111111-1111-4111-8111-111111111111")).join());
        assertEquals(1, client.callCount());
        assertEquals("POST", client.lastRequest().method());
        assertEquals("Bearer backend-secret", client.lastRequest().headers().firstValue("Authorization").orElseThrow());
        assertEquals("application/json", client.lastRequest().headers().firstValue("Content-Type").orElseThrow());
        assertEquals(Duration.ofSeconds(4), client.lastRequest().timeout().orElseThrow());
        assertEquals("11111111-1111-4111-8111-111111111111",
                client.lastRequest().headers().firstValue("Idempotency-Key").orElseThrow());
        com.google.gson.JsonObject body = com.google.gson.JsonParser.parseString(
                client.lastRequestBody()).getAsJsonObject();
        assertEquals(playerId.toString(), body.get("playerUuid").getAsString());
        assertEquals("survival-1", body.get("serverId").getAsString());
        assertEquals("survival", body.get("room").getAsString());
        assertTrue(body.get("muted").getAsBoolean());
        assertEquals(1L, body.get("revision").getAsLong());
        assertEquals("11111111-1111-4111-8111-111111111111",
                body.get("operationId").getAsString());

        assertEquals(URI.create("https://backend.example/moderation"), client.lastRequest().uri());
    }

    @Test
    void rejectsNonSuccessAndRedirectResponsesWithoutRetryingOrFollowingThem() {
        for (int status : new int[]{302, 401, 500}) {
            StubHttpClient client = new StubHttpClient(status, null);
            HttpVoiceModerationProvider provider = new HttpVoiceModerationProvider(
                    URI.create("https://backend.example/moderation"), "secret",
                    Duration.ofSeconds(2), client);
            assertThrows(CompletionException.class,
                    () -> provider.setMuted(UUID.randomUUID(), "server", "room", true, 1L, UUID.randomUUID()).join());
            assertEquals(1, client.callCount());
        }
    }

    @Test
    void cancelsUnusedResponseBodyAndCompletesFromHeaders() {
        StubHttpClient client = new StubHttpClient(200, null, true);
        HttpVoiceModerationProvider provider = new HttpVoiceModerationProvider(
                URI.create("https://backend.example/moderation"), "secret", Duration.ofSeconds(2), client);

        assertDoesNotThrow(() -> provider.setMuted(
                UUID.randomUUID(), "server", "room", true, 1L, UUID.randomUUID()).join());
        assertTrue(client.bodyCancelled(), "The unused body must be cancelled as soon as headers arrive.");
    }

    @Test
    void propagatesConnectionFailuresAndTimeouts() {
        for (Throwable failure : new Throwable[]{new java.io.IOException("offline"),
                new HttpTimeoutException("timed out")}) {
            StubHttpClient client = new StubHttpClient(failure);
            HttpVoiceModerationProvider provider = new HttpVoiceModerationProvider(
                    URI.create("https://backend.example/moderation"), "secret",
                    Duration.ofSeconds(2), client);
            assertThrows(CompletionException.class,
                    () -> provider.setMuted(UUID.randomUUID(), "server", "room", false, 1L, UUID.randomUUID()).join());
            assertEquals(1, client.callCount());
        }
    }
}

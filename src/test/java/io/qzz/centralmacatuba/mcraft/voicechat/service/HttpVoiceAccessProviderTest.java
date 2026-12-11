package io.qzz.centralmacatuba.mcraft.voicechat.service;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.*;

class HttpVoiceAccessProviderTest {
    @Test
    void rejectsNonHttpsEndpointAndBlankCredential() {
        assertThrows(IllegalArgumentException.class, () -> new HttpVoiceAccessProvider(
                URI.create("http://backend.example/access"), "secret", Duration.ofSeconds(5)));
        assertThrows(IllegalArgumentException.class, () -> new HttpVoiceAccessProvider(
                URI.create("https://backend.example/access"), " ", Duration.ofSeconds(5)));
    }

    @Test
    void rejectsInvalidRequestMetadata() {
        StubHttpClient client = new StubHttpClient(204, null);
        HttpVoiceAccessProvider provider = new HttpVoiceAccessProvider(
                URI.create("https://backend.example/access"), "secret", Duration.ofSeconds(5), client);

        assertThrows(CompletionException.class, () -> provider.setPermissionAllowed(
                UUID.randomUUID(), "server", "room", false, 0L, UUID.randomUUID()).join());
        assertEquals(0, client.callCount());
        assertThrows(CompletionException.class, () -> provider.setPermissionAllowed(
                UUID.randomUUID(), "server", "room", false, 1L, UUID.randomUUID(), "arbitrary").join());
        assertThrows(CompletionException.class, () -> provider.setPermissionAllowed(
                UUID.randomUUID(), "server" + (char) 10 + "forged", "room", false, 1L, UUID.randomUUID(), "player_quit").join());
        assertThrows(CompletionException.class, () -> provider.setPermissionAllowed(
                UUID.randomUUID(), "s".repeat(129), "room", false, 1L, UUID.randomUUID(), "player_quit").join());
        assertEquals(0, client.callCount());
    }

    @Test
    void sendsAuthenticatedPermissionSourceUpdateAndAcceptsSuccess() {
        StubHttpClient client = new StubHttpClient(204, null);
        HttpVoiceAccessProvider provider = new HttpVoiceAccessProvider(
                URI.create("https://backend.example/access"), "backend-secret",
                Duration.ofSeconds(4), client);
        UUID playerId = UUID.randomUUID();
        UUID operationId = UUID.fromString("22222222-2222-4222-8222-222222222222");

        assertDoesNotThrow(() -> provider.setPermissionAllowed(
                playerId, "survival-1", "survival", false, 7L, operationId, "player_quit").join());

        assertEquals(1, client.callCount());
        assertEquals("POST", client.lastRequest().method());
        assertEquals("Bearer backend-secret",
                client.lastRequest().headers().firstValue("Authorization").orElseThrow());
        assertEquals("application/json", client.lastRequest().headers().firstValue("Content-Type").orElseThrow());
        assertEquals("22222222-2222-4222-8222-222222222222",
                client.lastRequest().headers().firstValue("Idempotency-Key").orElseThrow());
        assertEquals(Duration.ofSeconds(4), client.lastRequest().timeout().orElseThrow());
        assertEquals(URI.create("https://backend.example/access"), client.lastRequest().uri());

        JsonObject body = JsonParser.parseString(client.lastRequestBody()).getAsJsonObject();
        assertEquals(playerId.toString(), body.get("playerUuid").getAsString());
        assertEquals("survival-1", body.get("serverId").getAsString());
        assertEquals("survival", body.get("room").getAsString());
        assertEquals("paper-permission", body.get("source").getAsString());
        assertFalse(body.get("allowed").getAsBoolean());
        assertEquals(7L, body.get("revision").getAsLong());
        assertEquals(operationId.toString(), body.get("operationId").getAsString());
        assertEquals("player_quit", body.get("reason").getAsString());
    }

    @Test
    void rejectsNonSuccessAndRedirectResponsesWithoutRetrying() {
        for (int status : new int[]{302, 401, 409, 500}) {
            StubHttpClient client = new StubHttpClient(status, null);
            HttpVoiceAccessProvider provider = new HttpVoiceAccessProvider(
                    URI.create("https://backend.example/access"), "secret", Duration.ofSeconds(2), client);
            assertThrows(CompletionException.class, () -> provider.setPermissionAllowed(
                    UUID.randomUUID(), "server", "room", false, 1L, UUID.randomUUID()).join());
            assertEquals(1, client.callCount());
        }
    }

    @Test
    void retriesOnlyTransientBackendHttpStatuses() {
        for (int status : new int[]{408, 425, 429, 500, 502, 503, 599}) {
            assertTrue(new VoiceBackendHttpException("temporary", status).isRetryable(), "status " + status);
        }
        for (int status : new int[]{400, 401, 403, 404, 409, 422}) {
            assertFalse(new VoiceBackendHttpException("permanent", status).isRetryable(), "status " + status);
        }
        assertFalse(VoiceBackendHttpException.isRetryable(new IllegalArgumentException("invalid scope")));
        assertTrue(VoiceBackendHttpException.isRetryable(new java.io.IOException("temporary network failure")));
    }
    @Test
    void cancelsUnusedResponseBodyAndCompletesFromHeaders() {
        StubHttpClient client = new StubHttpClient(503, null, true);
        HttpVoiceAccessProvider provider = new HttpVoiceAccessProvider(
                URI.create("https://backend.example/access"), "secret", Duration.ofSeconds(2), client);

        assertThrows(CompletionException.class, () -> provider.setPermissionAllowed(
                UUID.randomUUID(), "server", "room", false, 1L, UUID.randomUUID()).join());
        assertTrue(client.bodyCancelled(), "The unused body must be cancelled as soon as headers arrive.");
    }

    @Test
    void propagatesConnectionFailuresAndTimeouts() {
        for (Throwable failure : new Throwable[]{new java.io.IOException("offline"),
                new HttpTimeoutException("timed out")}) {
            StubHttpClient client = new StubHttpClient(failure);
            HttpVoiceAccessProvider provider = new HttpVoiceAccessProvider(
                    URI.create("https://backend.example/access"), "secret", Duration.ofSeconds(2), client);
            assertThrows(CompletionException.class, () -> provider.setPermissionAllowed(
                    UUID.randomUUID(), "server", "room", true, 1L, UUID.randomUUID()).join());
            assertEquals(1, client.callCount());
        }
    }
}

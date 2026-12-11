package io.qzz.centralmacatuba.mcraft.voicechat.service;

import com.google.gson.JsonObject;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Sends authoritative participant mute changes to the trusted voice backend. */
public final class HttpVoiceModerationProvider implements VoiceModerationProvider {
    private final URI endpoint;
    private final String bearerToken;
    private final HttpClient client;
    private final Duration requestTimeout;

    public HttpVoiceModerationProvider(URI endpoint, String bearerToken, Duration requestTimeout) {
        this(endpoint, bearerToken, requestTimeout, createHttpClient(requestTimeout));
    }

    HttpVoiceModerationProvider(URI endpoint, String bearerToken, Duration requestTimeout, HttpClient client) {
        if (endpoint == null || !"https".equalsIgnoreCase(endpoint.getScheme())
                || endpoint.getHost() == null || endpoint.getUserInfo() != null || endpoint.getFragment() != null) {
            throw new IllegalArgumentException("The moderation endpoint must be a valid HTTPS URL.");
        }
        String validatedBearerToken = BearerToken.requireValid(bearerToken);
        if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("The moderation request timeout must be positive.");
        }
        this.endpoint = endpoint;
        this.bearerToken = validatedBearerToken;
        this.requestTimeout = requestTimeout;
        this.client = Objects.requireNonNull(client, "client");
    }

    private static boolean isValidIdentifier(String value) {
        return value != null && !value.isBlank() && value.length() <= 128
                && value.chars().noneMatch(Character::isISOControl);
    }

    private static HttpResponse.BodyHandler<Void> cancelUnusedResponseBody() {
        return responseInfo -> new HttpResponse.BodySubscriber<>() {
            private final java.util.concurrent.CompletionStage<Void> body =
                    CompletableFuture.completedFuture(null);

            @Override public java.util.concurrent.CompletionStage<Void> getBody() { return body; }
            @Override public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) {
                subscription.cancel();
            }
            @Override public void onNext(java.util.List<java.nio.ByteBuffer> items) {}
            @Override public void onError(Throwable throwable) {}
            @Override public void onComplete() {}
        };
    }

    private static HttpClient createHttpClient(Duration timeout) {
        HttpClient.Builder builder = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER);
        if (timeout != null && !timeout.isZero() && !timeout.isNegative()) builder.connectTimeout(timeout);
        return builder.build();
    }

    @Override
    public void close() {
        // Durable access/moderation outboxes are persisted before dispatch; do not block server shutdown.
        client.shutdownNow();
    }

    @Override
    public CompletableFuture<Void> setMuted(UUID playerUuid, String serverId, String room, boolean muted,
                                            long revision, UUID operationId) {
        if (playerUuid == null || revision < 1 || operationId == null
                || !isValidIdentifier(serverId) || !isValidIdentifier(room)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                    "A player UUID, positive revision, operation ID, server ID, and room are required."));
        }
        JsonObject body = new JsonObject();
        body.addProperty("playerUuid", playerUuid.toString());
        body.addProperty("serverId", serverId);
        body.addProperty("room", room);
        body.addProperty("muted", muted);
        body.addProperty("revision", revision);
        body.addProperty("operationId", operationId.toString());
        HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(requestTimeout)
                .header("Authorization", "Bearer " + bearerToken)
                .header("Content-Type", "application/json").header("Accept", "application/json")
                .header("Cache-Control", "no-store")
                .header("Idempotency-Key", operationId.toString())
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        return client.sendAsync(request, cancelUnusedResponseBody()).thenApply(response -> {
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new CompletionException(new VoiceBackendHttpException(
                        "Voice moderation backend returned HTTP " + response.statusCode(),
                        response.statusCode()));
            }
            return null;
        });
    }
}

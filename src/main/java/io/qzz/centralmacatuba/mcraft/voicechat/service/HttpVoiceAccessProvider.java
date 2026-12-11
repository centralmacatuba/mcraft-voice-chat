package io.qzz.centralmacatuba.mcraft.voicechat.service;

import com.google.gson.JsonObject;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Sends Paper permission-source changes to the trusted backend admission-control endpoint. */
public final class HttpVoiceAccessProvider implements VoiceAccessProvider, AutoCloseable {
    private final URI endpoint;
    private final String bearerToken;
    private final HttpClient client;
    private final Duration requestTimeout;

    public HttpVoiceAccessProvider(URI endpoint, String bearerToken, Duration requestTimeout) {
        this(endpoint, bearerToken, requestTimeout, createHttpClient(requestTimeout));
    }

    HttpVoiceAccessProvider(URI endpoint, String bearerToken, Duration requestTimeout, HttpClient client) {
        if (endpoint == null || !"https".equalsIgnoreCase(endpoint.getScheme())
                || endpoint.getHost() == null || endpoint.getUserInfo() != null || endpoint.getFragment() != null) {
            throw new IllegalArgumentException("The access-control endpoint must be a valid HTTPS URL.");
        }
        String validatedBearerToken = BearerToken.requireValid(bearerToken);
        if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("The access-control request timeout must be positive.");
        }
        this.endpoint = endpoint;
        this.bearerToken = validatedBearerToken;
        this.requestTimeout = requestTimeout;
        this.client = Objects.requireNonNull(client, "client");
    }

    @Override
    public void close() {
        client.shutdownNow();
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
    public CompletableFuture<Void> setPermissionAllowed(UUID playerUuid, String serverId, String room,
                                                        boolean allowed, long revision, UUID operationId, String reason) {
        if (playerUuid == null || serverId == null || serverId.isBlank() || room == null || room.isBlank()
                || revision < 1 || operationId == null || reason == null || reason.isBlank()
                || reason.length() > 64 || reason.chars().anyMatch(Character::isISOControl)) {
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("Player, server, room, revision, and operation ID are required."));
        }
        JsonObject body = new JsonObject();
        body.addProperty("playerUuid", playerUuid.toString());
        body.addProperty("serverId", serverId);
        body.addProperty("room", room);
        body.addProperty("source", "paper-permission");
        body.addProperty("allowed", allowed);
        body.addProperty("revision", revision);
        body.addProperty("operationId", operationId.toString());
        body.addProperty("reason", reason);

        HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(requestTimeout)
                .header("Authorization", "Bearer " + bearerToken)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("Cache-Control", "no-store")
                .header("Idempotency-Key", operationId.toString())
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();

        return client.sendAsync(request, cancelUnusedResponseBody()).thenApply(response -> {
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new CompletionException(new IllegalStateException(
                        "Voice access-control backend returned HTTP " + response.statusCode()));
            }
            return null;
        });
    }
}

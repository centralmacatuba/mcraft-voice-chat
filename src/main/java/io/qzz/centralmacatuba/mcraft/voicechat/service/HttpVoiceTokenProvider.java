package io.qzz.centralmacatuba.mcraft.voicechat.service;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Calls a trusted server-side service that signs short-lived LiveKit participant tokens. */
public final class HttpVoiceTokenProvider implements VoiceTokenProvider {
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final long NBF_CLOCK_SKEW_SECONDS = 60L;
    private static final java.util.Set<String> ALLOWED_VIDEO_GRANT_FIELDS = java.util.Set.of(
            "room", "roomJoin", "canPublish", "canSubscribe", "canPublishSources");
    private final URI endpoint;
    private final String bearerToken;
    private final HttpClient client;
    private final Duration requestTimeout;
    private final Duration maxTokenLifetime;
    private final boolean allowInsecureLoopback;

    public HttpVoiceTokenProvider(URI endpoint, String bearerToken, Duration requestTimeout,
                                  Duration maxTokenLifetime) {
        this(endpoint, bearerToken, requestTimeout, maxTokenLifetime, false);
    }

    public HttpVoiceTokenProvider(URI endpoint, String bearerToken, Duration requestTimeout,
                                  Duration maxTokenLifetime, boolean allowInsecureLoopback) {
        this(endpoint, bearerToken, requestTimeout, maxTokenLifetime, allowInsecureLoopback,
                createHttpClient(requestTimeout));
    }

    HttpVoiceTokenProvider(URI endpoint, String bearerToken, Duration requestTimeout,
                           Duration maxTokenLifetime, boolean allowInsecureLoopback, HttpClient client) {
        if (endpoint == null || !"https".equalsIgnoreCase(endpoint.getScheme())
                || endpoint.getHost() == null || endpoint.getUserInfo() != null || endpoint.getFragment() != null) {
            throw new IllegalArgumentException("The token-provider endpoint must be a valid HTTPS URL.");
        }
        String validatedBearerToken = BearerToken.requireValid(bearerToken);
        if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()
                || maxTokenLifetime == null || maxTokenLifetime.isZero() || maxTokenLifetime.isNegative()) {
            throw new IllegalArgumentException("Token-provider timeouts must be positive.");
        }
        this.endpoint = endpoint;
        this.bearerToken = validatedBearerToken;
        this.requestTimeout = requestTimeout;
        this.maxTokenLifetime = maxTokenLifetime;
        this.allowInsecureLoopback = allowInsecureLoopback;
        this.client = Objects.requireNonNull(client, "client");
    }

    /** Releases outstanding token response subscriptions and the shared deadline worker. */
    public static void shutdownPendingRequests() {
        BoundedHttpBodySubscriber.shutdownAll();
    }

    static HttpClient createHttpClient(Duration timeout) {
        HttpClient.Builder builder = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER);
        if (timeout != null && !timeout.isZero() && !timeout.isNegative()) builder.connectTimeout(timeout);
        return builder.build();
    }

    @Override
    public void close() {
        // The manager invalidates pending token deliveries during shutdown; do not block server shutdown.
        client.shutdownNow();
    }

    @Override
    public CompletableFuture<VoiceCredentials> createSession(UUID playerUuid, String username,
                                                               String serverId, String room, boolean forceMuted) {
        JsonObject body = new JsonObject();
        body.addProperty("playerUuid", playerUuid.toString());
        body.addProperty("username", username);
        body.addProperty("serverId", serverId);
        body.addProperty("room", room);
        body.addProperty("forceMuted", forceMuted);

        HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(requestTimeout)
                .header("Authorization", "Bearer " + bearerToken)
                .header("Content-Type", "application/json").header("Accept", "application/json")
                .header("Cache-Control", "no-store")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();

        BoundedHttpBodySubscriber subscriber = new BoundedHttpBodySubscriber(MAX_RESPONSE_BYTES, requestTimeout);
        CompletableFuture<HttpResponse<byte[]>> exchange =
                client.sendAsync(request, ignored -> subscriber);
        subscriber.bindExchange(exchange);
        return exchange.thenApply(response -> {
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new CompletionException(new IllegalStateException(
                        "Token backend returned HTTP " + response.statusCode()));
            }
            try {
                JsonObject json = JsonParser.parseString(
                        new String(response.body(), StandardCharsets.UTF_8)).getAsJsonObject();
                String url = requiredString(json, "url");
                String responseRoom = requiredString(json, "room");
                String token = requiredString(json, "token");
                if (!room.equals(responseRoom)) {
                    throw new IllegalStateException("Token backend returned an unexpected room.");
                }
                validateLiveKitUrl(url, allowInsecureLoopback);
                validateTokenClaims(token, playerUuid, room, maxTokenLifetime, forceMuted);
                return new VoiceCredentials(url, responseRoom, token);
            } catch (CompletionException exception) {
                throw exception;
            } catch (RuntimeException exception) {
                throw new CompletionException(new IllegalStateException(
                        "Token backend returned an invalid response."));
            }
        });
    }

    static void validateLiveKitUrl(String value) {
        validateLiveKitUrl(value, false);
    }

    static void validateLiveKitUrl(String value, boolean allowInsecureLoopback) {
        URI uri = URI.create(value);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost();
        int port = uri.getPort();
        if (port < -1 || port > 65_535) {
            throw new IllegalStateException("LiveKit URL contains an invalid port.");
        }
        if (uri.getUserInfo() != null || uri.getFragment() != null) {
            throw new IllegalStateException("LiveKit URL must not contain user information or a fragment.");
        }
        if ("wss".equals(scheme) && host != null) return;
        if (allowInsecureLoopback && "ws".equals(scheme) && host != null
                && (host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1")
                || host.equals("::1") || host.equals("[::1]"))) return;
        throw new IllegalStateException("LiveKit URL must use wss://; ws:// requires explicit opt-in and a loopback host.");
    }

    static void validateTokenClaims(String token, UUID expectedIdentity, String expectedRoom, Duration maxLifetime) {
        validateTokenClaims(token, expectedIdentity, expectedRoom, maxLifetime, false);
    }

    static void validateTokenClaims(String token, UUID expectedIdentity, String expectedRoom,
                                    Duration maxLifetime, boolean forceMuted) {
        validateTokenClaims(token, expectedIdentity, expectedRoom, maxLifetime, forceMuted, Clock.systemUTC());
    }

    static void validateTokenClaims(String token, UUID expectedIdentity, String expectedRoom,
                                    Duration maxLifetime, boolean forceMuted, Clock clock) {
        Objects.requireNonNull(clock, "clock");
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3 || parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank()) {
            throw new IllegalStateException("LiveKit token is not a signed JWT.");
        }
        final JsonObject header;
        final JsonObject claims;
        try {
            header = decodeObject(parts[0]);
            claims = decodeObject(parts[1]);
            if (Base64.getUrlDecoder().decode(parts[2]).length == 0) {
                throw new IllegalStateException("LiveKit token has an empty signature.");
            }
        } catch (RuntimeException exception) {
            throw new IllegalStateException("LiveKit token has an invalid JWT encoding.");
        }
        if (!header.has("alg") || !header.get("alg").isJsonPrimitive()
                || !"HS256".equals(header.get("alg").getAsString())) {
            throw new IllegalStateException("LiveKit token must use the HS256 signing algorithm.");
        }
        if (!expectedIdentity.toString().equals(requiredString(claims, "sub"))) {
            throw new IllegalStateException("LiveKit token identity does not match the Minecraft player UUID.");
        }
        if (!claims.has("video") || !claims.get("video").isJsonObject()) {
            throw new IllegalStateException("LiveKit token is missing video grants.");
        }
        JsonObject video = claims.getAsJsonObject("video");
        validateVideoGrantFields(video);
        if (!expectedRoom.equals(requiredString(video, "room"))) {
            throw new IllegalStateException("LiveKit token is restricted to an unexpected room.");
        }
        requireTrue(video, "roomJoin", "LiveKit token does not grant room participation.");
        requireTrue(video, "canSubscribe", "LiveKit token does not grant audio subscriptions.");
        boolean canPublish = requiredBoolean(video, "canPublish");
        // The backend's persisted moderation policy is authoritative and may be stricter
        // than the local deny-only hint. A local mute must never be overridden by the token.
        if (forceMuted && canPublish) {
            throw new IllegalStateException("A force-muted participant token must not grant audio publishing.");
        }

        long now = clock.instant().getEpochSecond();
        long expiresAt = requiredIntegerDate(claims, "exp");
        // LiveKit Cloud uses nbf as the token-revocation cutoff. Require it rather than
        // silently accepting tokens that cannot participate in that revocation mechanism.
        long notBefore = requiredIntegerDate(claims, "nbf");
        if (notBefore < 0 || notBefore > now + NBF_CLOCK_SKEW_SECONDS) {
            throw new IllegalStateException("LiveKit token has an invalid or future not-before timestamp.");
        }
        if (expiresAt <= now || expiresAt <= notBefore
                || expiresAt - notBefore > maxLifetime.toSeconds()) {
            throw new IllegalStateException("LiveKit token is expired or exceeds the configured lifetime.");
        }
    }

    /**
     * The plugin only needs room participation, audio publishing, and audio subscriptions.
     * Reject unknown/future grants rather than accidentally forwarding administrative or
     * data-publishing privileges to a browser client.
     */
    private static void validateVideoGrantFields(JsonObject video) {
        for (String field : video.keySet()) {
            if (!ALLOWED_VIDEO_GRANT_FIELDS.contains(field)) {
                throw new IllegalStateException("LiveKit token contains an unsupported video grant: " + field);
            }
        }
        if (video.has("canPublishSources")) {
            var sources = video.get("canPublishSources");
            if (!sources.isJsonArray() || sources.getAsJsonArray().size() != 1
                    || !sources.getAsJsonArray().get(0).isJsonPrimitive()
                    || !"microphone".equals(sources.getAsJsonArray().get(0).getAsString())) {
                throw new IllegalStateException("LiveKit token may publish microphone audio only.");
            }
        }
    }

    private static long requiredIntegerDate(JsonObject claims, String key) {
        if (!claims.has(key) || !claims.get(key).isJsonPrimitive()
                || !claims.get(key).getAsJsonPrimitive().isNumber()) {
            throw new IllegalStateException("Missing NumericDate claim: " + key);
        }
        try {
            return new BigDecimal(claims.get(key).getAsString()).longValueExact();
        } catch (NumberFormatException | ArithmeticException exception) {
            throw new IllegalStateException("JWT NumericDate claim must be an integer: " + key);
        }
    }

    private static JsonObject decodeObject(String value) {
        return JsonParser.parseString(new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8))
                .getAsJsonObject();
    }

    private static void requireTrue(JsonObject json, String key, String errorMessage) {
        if (!requiredBoolean(json, key)) throw new IllegalStateException(errorMessage);
    }

    private static boolean requiredBoolean(JsonObject json, String key) {
        if (!json.has(key) || !json.get(key).isJsonPrimitive()
                || !json.get(key).getAsJsonPrimitive().isBoolean()) {
            throw new IllegalStateException("Missing boolean field: " + key);
        }
        return json.get(key).getAsBoolean();
    }

    private static String requiredString(JsonObject json, String key) {
        if (!json.has(key) || !json.get(key).isJsonPrimitive()
                || !json.get(key).getAsJsonPrimitive().isString()) {
            throw new IllegalStateException("Missing string field: " + key);
        }
        String value = json.get(key).getAsString();
        if (value.isBlank()) throw new IllegalStateException("Empty string field: " + key);
        return value;
    }
}
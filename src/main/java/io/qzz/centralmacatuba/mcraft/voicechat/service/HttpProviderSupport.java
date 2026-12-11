package io.qzz.centralmacatuba.mcraft.voicechat.service;

import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

/** Shared safe defaults for authenticated backend HTTP providers. */
final class HttpProviderSupport {
    private HttpProviderSupport() { }

    static HttpClient createHttpClient(Duration timeout) {
        HttpClient.Builder builder = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER);
        if (timeout != null && !timeout.isZero() && !timeout.isNegative()) builder.connectTimeout(timeout);
        return builder.build();
    }

    static HttpResponse.BodyHandler<Void> cancelUnusedResponseBody() {
        return responseInfo -> new HttpResponse.BodySubscriber<>() {
            private final java.util.concurrent.CompletionStage<Void> body =
                    CompletableFuture.completedFuture(null);

            @Override public java.util.concurrent.CompletionStage<Void> getBody() { return body; }
            @Override public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) {
                subscription.cancel();
            }
            @Override public void onNext(java.util.List<java.nio.ByteBuffer> items) { }
            @Override public void onError(Throwable throwable) { }
            @Override public void onComplete() { }
        };
    }
}

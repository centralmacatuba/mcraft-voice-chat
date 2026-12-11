package io.qzz.centralmacatuba.mcraft.voicechat.service;

import java.util.concurrent.CompletionException;

/** HTTP failure from the trusted voice backend, classified for bounded retry policy. */
public final class VoiceBackendHttpException extends RuntimeException {
    private final int statusCode;

    public VoiceBackendHttpException(String message, int statusCode) {
        super(message);
        this.statusCode = statusCode;
    }

    public int statusCode() {
        return statusCode;
    }

    /** Retry only transient statuses; permanent 4xx responses require operator or policy action. */
    public boolean isRetryable() {
        return statusCode == 408 || statusCode == 425 || statusCode == 429
                || (statusCode >= 500 && statusCode <= 599);
    }

    public static boolean isRetryable(Throwable failure) {
        Throwable current = failure;
        while (current instanceof CompletionException && current.getCause() != null) {
            current = current.getCause();
        }
        if (current instanceof VoiceBackendHttpException backendFailure) return backendFailure.isRetryable();
        if (current instanceof IllegalArgumentException || current instanceof SecurityException) return false;
        return true;
    }
}

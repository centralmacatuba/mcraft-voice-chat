package io.qzz.centralmacatuba.mcraft.voicechat.service;

/** HTTP failure from a voice backend, classified for bounded retry decisions. */
final class VoiceBackendHttpException extends IllegalStateException {
    private final int statusCode;

    VoiceBackendHttpException(String operation, int statusCode) {
        super(operation + " backend returned HTTP " + statusCode);
        this.statusCode = statusCode;
    }

    int statusCode() {
        return statusCode;
    }

    boolean isRetryable() {
        return statusCode == 408 || statusCode == 425 || statusCode == 429
                || (statusCode >= 500 && statusCode <= 599);
    }

    static boolean isRetryable(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof VoiceBackendHttpException httpFailure) return httpFailure.isRetryable();
        }
        // Transport errors and unknown outcomes remain retryable.
        return true;
    }
}

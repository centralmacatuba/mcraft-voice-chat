package io.qzz.centralmacatuba.mcraft.voicechat.service;

/** Validates credentials before they are inserted into HTTP header values. */
final class BearerToken {
    private static final String INVALID_MESSAGE = "The backend bearer token contains invalid characters.";

    private BearerToken() {
    }

    static String requireValid(String value) {
        if (value == null || value.isBlank()
                || value.length() > 8_192
                || !value.matches("[A-Za-z0-9\\-._~+/]+=*")) {
            // Never include the rejected value or an HttpRequest header exception in this message.
            throw new IllegalArgumentException(INVALID_MESSAGE);
        }
        return value;
    }
}

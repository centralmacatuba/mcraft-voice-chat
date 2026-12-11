package io.qzz.centralmacatuba.mcraft.voicechat.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BearerTokenTest {
    @Test
    void rejectsLineBreaksAndControlCharactersWithoutEchoingTheCredential() {
        String invalid = "fixture-secret\r\nInjected: value";
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class, () -> BearerToken.requireValid(invalid));
        assertEquals("The backend bearer token contains invalid characters.", error.getMessage());
    }

    @Test
    void rejectsWhitespaceAndOversizedCredentials() {
        assertThrows(IllegalArgumentException.class, () -> BearerToken.requireValid("contains spaces"));
        assertThrows(IllegalArgumentException.class, () -> BearerToken.requireValid("x".repeat(8_193)));
    }

    @Test
    void acceptsBearerTokenSyntax() {
        assertEquals("abc-._~+/==", BearerToken.requireValid("abc-._~+/=="));
    }
}

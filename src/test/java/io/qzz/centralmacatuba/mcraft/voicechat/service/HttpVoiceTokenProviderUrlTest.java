package io.qzz.centralmacatuba.mcraft.voicechat.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HttpVoiceTokenProviderUrlTest {
    @Test
    void acceptsSecureWebSocketUrlByDefault() {
        assertDoesNotThrow(() -> HttpVoiceTokenProvider.validateLiveKitUrl("wss://livekit.example.net"));
    }

    @Test
    void rejectsInsecureLoopbackUrlByDefault() {
        assertThrows(IllegalStateException.class,
                () -> HttpVoiceTokenProvider.validateLiveKitUrl("ws://127.0.0.1:7880"));
    }

    @Test
    void acceptsInsecureLoopbackUrlOnlyWithExplicitOptIn() {
        assertDoesNotThrow(() ->
                HttpVoiceTokenProvider.validateLiveKitUrl("ws://localhost:7880", true));
    }

    @Test
    void rejectsRemoteInsecureUrlEvenWithLoopbackOptIn() {
        assertThrows(IllegalStateException.class,
                () -> HttpVoiceTokenProvider.validateLiveKitUrl("ws://livekit.example.net", true));
    }

    @Test
    void rejectsUrlWithUserInformation() {
        assertThrows(IllegalStateException.class,
                () -> HttpVoiceTokenProvider.validateLiveKitUrl("wss://user:password@livekit.example.net"));
    }

    @Test
    void acceptsIpv6LoopbackOnlyWithExplicitOptIn() {
        assertDoesNotThrow(() ->
                HttpVoiceTokenProvider.validateLiveKitUrl("ws://[::1]:7880", true));
    }

    @Test
    void rejectsIpv6LoopbackByDefault() {
        assertThrows(IllegalStateException.class,
                () -> HttpVoiceTokenProvider.validateLiveKitUrl("ws://[::1]:7880"));
    }

    @Test
    void rejectsEmptyHost() {
        assertThrows(IllegalStateException.class,
                () -> HttpVoiceTokenProvider.validateLiveKitUrl("wss:///voice"));
    }

    @Test
    void rejectsHttpAndHttpsSchemes() {
        for (String value : new String[]{"http://livekit.example.net", "https://livekit.example.net"}) {
            assertThrows(IllegalStateException.class, () -> HttpVoiceTokenProvider.validateLiveKitUrl(value));
        }
    }

    @Test
    void rejectsHostsThatOnlyResembleLoopback() {
        for (String value : new String[]{"ws://localhost.evil.com", "ws://127.0.0.1.evil.com"}) {
            assertThrows(IllegalStateException.class,
                    () -> HttpVoiceTokenProvider.validateLiveKitUrl(value, true));
        }
    }

    @Test
    void acceptsMissingAndValidPorts() {
        assertDoesNotThrow(() -> HttpVoiceTokenProvider.validateLiveKitUrl("wss://livekit.example.net"));
        assertDoesNotThrow(() -> HttpVoiceTokenProvider.validateLiveKitUrl("wss://livekit.example.net:7880"));
    }

    @Test
    void rejectsPortAboveMaximum() {
        assertThrows(IllegalStateException.class,
                () -> HttpVoiceTokenProvider.validateLiveKitUrl("wss://livekit.example.net:65536"));
    }

    @Test
    void rejectsUrlWithFragment() {
        assertThrows(IllegalStateException.class,
                () -> HttpVoiceTokenProvider.validateLiveKitUrl("wss://livekit.example.net/#fragment"));
    }
}

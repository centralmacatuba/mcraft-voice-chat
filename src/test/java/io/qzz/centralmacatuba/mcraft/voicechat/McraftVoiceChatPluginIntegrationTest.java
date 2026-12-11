package io.qzz.centralmacatuba.mcraft.voicechat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises plugin loading and command registration against a simulated Paper server.
 * External LiveKit and client interoperability remains covered by the manual E2E plan.
 */
class McraftVoiceChatPluginIntegrationTest {
    private ServerMock server;
    private McraftVoiceChatPlugin plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.load(McraftVoiceChatPlugin.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void enablesWithoutBackendAndKeepsStatusCommandAvailable() {
        assertTrue(plugin.isEnabled(), "Missing optional backend configuration must not disable the plugin");
        assertFalse(plugin.isVoiceChatConfigured(), "Voice chat must report unavailable without a token backend");
        assertFalse(plugin.isServerModerationAvailable(), "Moderation must remain unavailable without its backend");
        assertFalse(plugin.isServerAccessControlAvailable(),
                "Remote participant revocation must remain unavailable without its access-control endpoint");
        assertEquals(0, plugin.getActiveVoiceSessionCount());

        assertNotNull(plugin.getCommand("mcraftvoice"));
        assertTrue(server.dispatchCommand(server.getConsoleSender(), "mcraftvoice status"));
    }


    @Test
    void restrictsVoiceStatusDiagnosticsToOperators() {
        PlayerMock player = server.addPlayer("StatusViewer");
        assertFalse(player.hasPermission("mcraftvoice.status"));

        assertTrue(server.dispatchCommand(player, "mcraftvoice status"));
        var message = player.nextComponentMessage();
        assertNotNull(message);
        assertTrue(message.toString().contains("não tem permissão"));
    }
    @Test
    void disablesPluginWhenConfiguredAccessControlEndpointIsInvalid() {
        plugin.getConfig().set("voice-chat.token-provider.endpoint", "https://token.example/session");
        // Select a harmless existing environment value accepted by the Bearer header validator;
        // this keeps the test independent of GitHub-specific environment variables.
        plugin.getConfig().set("voice-chat.token-provider.bearer-token-env",
                validBearerTokenEnvironmentVariable());
        plugin.getConfig().set("voice-chat.access-control.endpoint", "http://backend.example/access");

        plugin.onEnable();

        assertFalse(plugin.isEnabled(),
                "An invalid configured access-control endpoint must not silently disable remote authorization.");
    }

    @Test
    void keepsRemoteAccessRecoveryEnabledWhenTokenProviderConfigurationIsInvalid() {
        plugin.getConfig().set("voice-chat.token-provider.endpoint", "http://token.example/session");
        plugin.getConfig().set("voice-chat.token-provider.bearer-token-env",
                validBearerTokenEnvironmentVariable());
        plugin.getConfig().set("voice-chat.access-control.endpoint", "https://backend.example/access");

        plugin.onEnable();

        assertTrue(plugin.isEnabled(),
                "An invalid token endpoint must not disable pending remote access recovery.");
        assertTrue(plugin.isServerAccessControlAvailable(),
                "The valid access-control provider must remain available for durable revocations.");
        assertFalse(plugin.isVoiceChatConfigured());
    }

    @Test
    void disablesStartupWhenAccessControlIsConfiguredWithoutItsBearerCredential() {
        plugin.getConfig().set("voice-chat.token-provider.bearer-token-env",
                "MCRAFT_TEST_MISSING_TOKEN_" + System.nanoTime());
        plugin.getConfig().set("voice-chat.access-control.endpoint", "https://backend.example/access");

        plugin.onEnable();

        assertFalse(plugin.isEnabled(),
                "A configured access-control endpoint without credentials must fail closed.");
    }

    private static String validBearerTokenEnvironmentVariable() {
        assertEquals("synthetic-test-bearer-token", System.getenv("MCRAFT_TEST_BEARER_TOKEN"),
                "Gradle must provide the deterministic synthetic credential to lifecycle tests.");
        return "MCRAFT_TEST_BEARER_TOKEN";
    }

    @Test
    void registersTheShortCommandAlias() {
        assertTrue(server.dispatchCommand(server.getConsoleSender(), "mwcvoice status"));
    }

}

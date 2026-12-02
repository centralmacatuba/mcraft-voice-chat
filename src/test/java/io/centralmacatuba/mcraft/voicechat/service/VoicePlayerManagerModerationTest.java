package io.centralmacatuba.mcraft.voicechat.service;

import io.centralmacatuba.mcraft.voicechat.McraftVoiceChatPlugin;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class VoicePlayerManagerModerationTest {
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
    void pendingOperationsForSamePlayerRemainIndependentAcrossServerAndRoomScopes() throws Exception {
        UUID playerId = UUID.randomUUID();
        plugin.getConfig().set("voice-chat.session.server-id", "server-a");
        plugin.getConfig().set("voice-chat.session.room", "room-a");
        VoicePlayerManager manager = new VoicePlayerManager(plugin, null);

        VoicePlayerManager.ModerationOperation roomA =
                manager.prepareModerationOperation(playerId, "server-a", "room-a", true);
        VoicePlayerManager.ModerationOperation roomB =
                manager.prepareModerationOperation(playerId, "server-b", "room-b", false);

        YamlConfiguration state = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        String pathA = "voice-chat.moderation.pending-operations."
                + scopeKey(playerId, "server-a", "room-a");
        String pathB = "voice-chat.moderation.pending-operations."
                + scopeKey(playerId, "server-b", "room-b");
        assertTrue(state.contains(pathA));
        assertTrue(state.contains(pathB));

        List<String> dispatched = new ArrayList<>();
        manager.setModerationProvider((uuid, serverId, room, muted, revision, operationId) -> {
            dispatched.add(serverId + "|" + room + "|" + muted);
            return new CompletableFuture<>();
        });
        manager.reconcilePendingModerationOperations();

        assertEquals(List.of("server-a|room-a|true", "server-b|room-b|false"), dispatched);
        assertTrue(manager.completeModerationOperation(roomA));

        YamlConfiguration afterRoomA = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        assertFalse(afterRoomA.contains(pathA));
        assertTrue(afterRoomA.contains(pathB),
                "Completing the operation in room A must not erase room B's pending operation.");
    }

    @Test
    void migratesLegacyUuidKeyedPendingOperationToItsOriginalScope() throws Exception {
        UUID playerId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        YamlConfiguration state = new YamlConfiguration();
        String legacyPath = "voice-chat.moderation.pending-operations." + playerId;
        state.createSection(legacyPath, Map.of(
                "server-id", "legacy-server",
                "room", "legacy-room",
                "muted", true,
                "revision", 7L,
                "operation-id", operationId.toString()));
        state.save(new File(plugin.getDataFolder(), "state.yml"));

        new VoicePlayerManager(plugin, null);

        YamlConfiguration migrated = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        String scopedPath = "voice-chat.moderation.pending-operations."
                + scopeKey(playerId, "legacy-server", "legacy-room");
        assertFalse(migrated.contains(legacyPath));
        assertTrue(migrated.contains(scopedPath));
        assertEquals(playerId.toString(), migrated.getString(scopedPath + ".player-id"));
        assertEquals(operationId.toString(), migrated.getString(scopedPath + ".operation-id"));
    }

    private static String scopeKey(UUID playerId, String serverId, String room) {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        return playerId + "|" + encoder.encodeToString(serverId.getBytes(StandardCharsets.UTF_8))
                + "|" + encoder.encodeToString(room.getBytes(StandardCharsets.UTF_8));
    }
}

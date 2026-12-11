package io.qzz.centralmacatuba.mcraft.voicechat.service;

import com.google.gson.JsonObject;
import io.qzz.centralmacatuba.mcraft.voicechat.McraftVoiceChatPlugin;
import io.qzz.centralmacatuba.mcraft.voicechat.protocol.VoiceMessageCodec;
import org.bukkit.entity.Player;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class VoicePlayerManagerPermissionTest {
    private ServerMock server;
    private McraftVoiceChatPlugin plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.load(McraftVoiceChatPlugin.class);
        server.getMessenger().registerOutgoingPluginChannel(plugin, VoiceMessageCodec.CHANNEL);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void refusesToResetASemanticallyCorruptAccessRevision() throws Exception {
        UUID playerId = UUID.randomUUID();
        YamlConfiguration state = new YamlConfiguration();
        state.set("voice-chat.access-control.revisions." + playerId, "not-a-number");
        state.save(new File(plugin.getDataFolder(), "state.yml"));

        assertThrows(IllegalStateException.class, () -> new VoicePlayerManager(plugin, null, null));
    }

    @Test
    void refusesToDiscardAnInvalidDurableAccessMarker() throws Exception {
        YamlConfiguration state = new YamlConfiguration();
        state.set("voice-chat.access-control.remote-allowed-scopes", List.of("corrupt-marker"));
        state.save(new File(plugin.getDataFolder(), "state.yml"));

        assertThrows(IllegalStateException.class, () -> new VoicePlayerManager(plugin, null, null));
    }

    @Test
    void refusesToReplayASemanticallyCorruptPendingModerationOperation() throws Exception {
        UUID playerId = UUID.randomUUID();
        String key = VoicePlayerManager.moderationScopeKey(playerId, "server", "room");
        YamlConfiguration state = new YamlConfiguration();
        state.createSection("voice-chat.moderation.pending-operations." + key, Map.of(
                "player-id", playerId.toString(), "server-id", "server", "room", "room",
                "muted", true, "revision", -1L, "operation-id", UUID.randomUUID().toString()));
        state.save(new File(plugin.getDataFolder(), "state.yml"));

        assertThrows(IllegalStateException.class, () -> new VoicePlayerManager(plugin, null, null));
    }
    @Test
    void persistsAndSendsPlayerQuitAuditReason() throws Exception {
        Player player = addVoicePlayer();
        List<String> reasons = new ArrayList<>();
        CompletableFuture<Void> pending = new CompletableFuture<>();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            reasons.add(reason);
            return pending;
        };
        VoicePlayerManager manager = new VoicePlayerManager(plugin, null, accessProvider);

        manager.onPlayerQuit(player);

        assertEquals(List.of("player_quit"), reasons);
        YamlConfiguration state = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        List<String> markers = state.getStringList("voice-chat.access-control.pending-denial-scopes");
        assertEquals(1, markers.size());
        String[] fields = markers.get(0).split("\\|", -1);
        assertEquals("player_quit", new String(Base64.getUrlDecoder().decode(fields[5]),
                java.nio.charset.StandardCharsets.UTF_8));
    }
    @Test
    void clientDisableSendsHigherRevisionRemoteDenialAndInvalidatesPendingGrant() throws Exception {
        Player player = addVoicePlayer();
        List<Boolean> allowedStates = new ArrayList<>();
        List<String> reasons = new ArrayList<>();
        List<CompletableFuture<Void>> responses = new ArrayList<>();
        AtomicInteger tokenRequests = new AtomicInteger();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            allowedStates.add(allowed);
            reasons.add(reason);
            CompletableFuture<Void> response = new CompletableFuture<>();
            responses.add(response);
            return response;
        };
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> {
                    tokenRequests.incrementAndGet();
                    return CompletableFuture.completedFuture(credentials());
                }, accessProvider);

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("disable", new JsonObject()));

        assertEquals(List.of(true, false), allowedStates);
        assertEquals("client_disabled", reasons.get(1));
        assertEquals(0, tokenRequests.get());
        responses.get(0).complete(null);
        server.getScheduler().performOneTick();
        assertEquals(0, tokenRequests.get(), "A late grant acknowledgement must not issue a token after disable.");
        responses.get(1).complete(null);
        server.getScheduler().performOneTick();
        assertTrue(manager.getActivePlayers().isEmpty());
    }
    @Test
    void pendingMuteInvalidatesAnInFlightUnmutedTokenBeforeSessionActivation() throws Exception {
        Player player = addVoicePlayer();
        List<Boolean> forceMutedRequests = new ArrayList<>();
        List<CompletableFuture<VoiceCredentials>> responses = new ArrayList<>();
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> {
                    forceMutedRequests.add(forceMuted);
                    CompletableFuture<VoiceCredentials> response = new CompletableFuture<>();
                    responses.add(response);
                    return response;
                });

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        assertEquals(List.of(false), forceMutedRequests);

        manager.setForceMuted(player.getUniqueId(), true);
        responses.get(0).complete(credentials());
        server.getScheduler().performOneTick();

        assertEquals(List.of(false, true), forceMutedRequests,
                "A pending local deny must force token provisioning to be repeated with forceMuted=true.");
        assertTrue(manager.getActivePlayers().isEmpty(),
                "The stale unmuted token must not activate a voice session.");

        responses.get(1).complete(credentials());
        server.getScheduler().performOneTick();
        assertEquals(1, manager.getActivePlayers().size());
        assertTrue(manager.isForceMuted(player.getUniqueId()));
    }

    @Test
    void doesNotDeliverTokenWhileScopedModerationOperationIsPending() throws Exception {
        Player player = addVoicePlayer();
        AtomicInteger tokenRequests = new AtomicInteger();
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> {
                    tokenRequests.incrementAndGet();
                    return CompletableFuture.completedFuture(credentials());
                });
        manager.prepareModerationOperation(player.getUniqueId(), plugin.getServerId(), plugin.getRoomName(), true);

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        server.getScheduler().performOneTick();

        assertEquals(0, tokenRequests.get(),
                "Token provisioning must not start while the scoped moderation operation is unresolved.");
        assertTrue(manager.getActivePlayers().isEmpty());
        assertTrue(manager.hasPendingModerationOperation(
                player.getUniqueId(), plugin.getServerId(), plugin.getRoomName()));
    }

    @Test
    void blocksNewAdmissionUntilRecoveredDenialIsAcknowledged() throws Exception {
        Player player = addVoicePlayer();
        UUID playerId = player.getUniqueId();
        YamlConfiguration state = new YamlConfiguration();
        state.set("voice-chat.access-control.remote-allowed-scopes",
                List.of(accessMarker(playerId, plugin.getServerId(), plugin.getRoomName(), 4L, UUID.randomUUID())));
        state.save(new File(plugin.getDataFolder(), "state.yml"));

        AtomicInteger tokenRequests = new AtomicInteger();
        List<CompletableFuture<Void>> accessResponses = new ArrayList<>();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            if (allowed) return CompletableFuture.completedFuture(null);
            CompletableFuture<Void> response = new CompletableFuture<>();
            accessResponses.add(response);
            return response;
        };
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> {
                    tokenRequests.incrementAndGet();
                    return CompletableFuture.completedFuture(credentials());
                }, accessProvider);
        manager.reconcilePendingAccessDenials();

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        assertEquals(0, tokenRequests.get(),
                "A new grant must wait until the recovered denial is acknowledged.");
        assertTrue(manager.getActivePlayers().isEmpty());

        accessResponses.get(0).complete(null);
        server.getScheduler().performOneTick();
        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        for (int tick = 0; tick < 3; tick++) server.getScheduler().performOneTick();
        assertEquals(1, tokenRequests.get(),
                "Admission may proceed after the prior scoped denial is durably acknowledged.");
    }

    @Test
    void removesAnActiveSessionWhenUsePermissionIsRevoked() throws Exception {
        Player player = addVoicePlayer();
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) ->
                        CompletableFuture.completedFuture(credentials()));

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        server.getScheduler().performOneTick();
        assertEquals(1, manager.getActivePlayers().size());

        player.addAttachment(plugin).setPermission("mcraftvoice.use", false);
        manager.enforceCurrentPermissions();

        assertTrue(manager.getActivePlayers().isEmpty());
    }

    @Test
    void discardsCredentialsThatCompleteAfterPendingPermissionIsRevoked() throws Exception {
        Player player = addVoicePlayer();
        CompletableFuture<VoiceCredentials> pending = new CompletableFuture<>();
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> pending);

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        player.addAttachment(plugin).setPermission("mcraftvoice.use", false);
        manager.enforceCurrentPermissions();

        pending.complete(credentials());
        server.getScheduler().performOneTick();

        assertTrue(manager.getActivePlayers().isEmpty());
    }

    @Test
    void migratesLegacyDynamicStateOutOfConfigWithoutLosingRevisionsOrMutePolicy() throws Exception {
        UUID playerId = UUID.randomUUID();
        plugin.getConfig().set("voice-chat.moderation.revisions." + playerId, 5L);
        plugin.getConfig().set("voice-chat.moderation.muted-players", List.of(playerId.toString()));
        plugin.getConfig().set("voice-chat.session.room", "administrator-edited-room");
        plugin.saveConfig();

        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()));

        assertEquals(6L, manager.allocateModerationRevision(playerId));
        assertTrue(manager.isForceMuted(playerId));
        YamlConfiguration state = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        assertEquals(6L, state.getLong("voice-chat.moderation.revisions." + playerId));
        assertTrue(state.getStringList(manager.scopedMutedPlayersPath()).contains(playerId.toString()));

        YamlConfiguration config = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "config.yml"));
        assertEquals("administrator-edited-room", config.getString("voice-chat.session.room"));
        assertFalse(config.contains("voice-chat.moderation.revisions"));
        assertFalse(config.contains("voice-chat.moderation.muted-players"));
    }

    @Test
    void replaysPendingUnmuteAfterRestartAndUpdatesLocalMirrorOnlyAfterConfirmation() throws Exception {
        UUID playerId = UUID.randomUUID();
        VoicePlayerManager original = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()));
        original.setForceMuted(playerId, true);
        VoicePlayerManager.ModerationOperation operation = original.prepareModerationOperation(
                playerId, plugin.getServerId(), plugin.getRoomName(), false);
        assertTrue(original.isForceMuted(playerId),
                "An unmute must keep the local deny until the backend confirms.");

        List<VoicePlayerManager.ModerationOperation> replayed = new ArrayList<>();
        VoiceModerationProvider provider = (uuid, serverId, room, muted, revision, operationId) -> {
            replayed.add(new VoicePlayerManager.ModerationOperation(
                    uuid, serverId, room, muted, revision, operationId));
            return CompletableFuture.completedFuture(null);
        };
        VoicePlayerManager restarted = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()));
        restarted.setModerationProvider(provider);
        restarted.reconcilePendingModerationOperations();
        server.getScheduler().performOneTick();

        assertEquals(List.of(operation), replayed,
                "Startup must retry the exact persisted revision and idempotency key.");
        assertFalse(restarted.isForceMuted(playerId),
                "The local mute mirror is cleared only after the replayed unmute is confirmed.");
        YamlConfiguration state = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        assertFalse(state.contains("voice-chat.moderation.pending-operations."
                + VoicePlayerManager.moderationScopeKey(playerId, plugin.getServerId(), plugin.getRoomName())));
    }

    @Test
    void retriesTimedOutUnmuteWithSameRevisionAndOperationId() throws Exception {
        UUID playerId = UUID.randomUUID();
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()));
        manager.setForceMuted(playerId, true);
        VoicePlayerManager.ModerationOperation operation = manager.prepareModerationOperation(
                playerId, plugin.getServerId(), plugin.getRoomName(), false);
        List<VoicePlayerManager.ModerationOperation> attempts = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        manager.setModerationProvider((uuid, serverId, room, muted, revision, operationId) -> {
            attempts.add(new VoicePlayerManager.ModerationOperation(
                    uuid, serverId, room, muted, revision, operationId));
            return calls.incrementAndGet() == 1
                    ? CompletableFuture.failedFuture(new java.util.concurrent.TimeoutException("simulated timeout"))
                    : CompletableFuture.completedFuture(null);
        });

        manager.reconcilePendingModerationOperations();
        server.getScheduler().performOneTick();
        assertEquals(1, attempts.size());
        assertTrue(manager.isForceMuted(playerId));

        // Simulate the durable replay path after an uncertain first response.
        manager.reconcilePendingModerationOperations();
        server.getScheduler().performOneTick();

        assertEquals(2, attempts.size());
        assertEquals(operation, attempts.get(0));
        assertEquals(operation, attempts.get(1),
                "Retries must reuse the same revision and operation ID for backend idempotency.");
        assertFalse(manager.isForceMuted(playerId));
    }

    @Test
    void persistsMonotonicModerationRevisionsBeforeReturning() {
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()));
        UUID playerId = UUID.randomUUID();

        assertEquals(1L, manager.allocateModerationRevision(playerId));
        assertEquals(2L, manager.allocateModerationRevision(playerId));

        YamlConfiguration persisted = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        assertEquals(2L, persisted.getLong("voice-chat.moderation.revisions." + playerId));
    }

    @Test
    void localMuteMirrorDoesNotLeakAcrossServerRoomScopes() throws Exception {
        UUID playerId = UUID.randomUUID();
        VoicePlayerManager firstScope = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()));
        firstScope.setForceMuted(playerId, true);
        String firstScopePath = firstScope.scopedMutedPlayersPath();

        plugin.getConfig().set("voice-chat.session.room", "another-room");
        VoicePlayerManager secondScope = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()));

        assertNotEquals(firstScopePath, secondScope.scopedMutedPlayersPath());
        assertTrue(firstScope.isForceMuted(playerId));
        assertFalse(secondScope.isForceMuted(playerId),
                "A mute in one LiveKit server/room scope must not affect another scope.");
    }

    @Test
    void persistsLocalMuteMirrorOnlyAfterWritingConfig() throws Exception {
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()));
        UUID playerId = UUID.randomUUID();

        manager.setForceMuted(playerId, true);

        assertTrue(manager.isForceMuted(playerId));
        YamlConfiguration persisted = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        assertTrue(persisted.getStringList(manager.scopedMutedPlayersPath()).contains(playerId.toString()));
    }


    @Test
    void synchronizesPermissionGrantBeforeTokenAndRevokesRemoteAccessOnPermissionLoss() throws Exception {
        List<Boolean> allowedStates = new ArrayList<>();
        List<Long> revisions = new ArrayList<>();
        AtomicInteger tokenRequests = new AtomicInteger();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            allowedStates.add(allowed);
            revisions.add(revision);
            return CompletableFuture.completedFuture(null);
        };
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> {
                    tokenRequests.incrementAndGet();
                    return CompletableFuture.completedFuture(credentials());
                }, accessProvider);
        Player player = addVoicePlayer();

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));

        assertEquals(List.of(true), allowedStates);
        assertEquals(0, tokenRequests.get(), "Token issuance must wait for remote permission synchronization.");
        server.getScheduler().performOneTick();
        server.getScheduler().performOneTick();
        assertEquals(1, tokenRequests.get());
        assertEquals(1, manager.getActivePlayers().size());

        player.addAttachment(plugin).setPermission("mcraftvoice.use", false);
        manager.enforceCurrentPermissions();

        assertTrue(manager.getActivePlayers().isEmpty(), "Local access must be revoked immediately.");
        assertEquals(List.of(true, false), allowedStates);
        assertEquals(List.of(1L, 2L), revisions);
    }

    @Test
    void latePermissionGrantSyncCannotRestoreAccessAfterNewerRevocation() throws Exception {
        List<Boolean> allowedStates = new ArrayList<>();
        List<Long> revisions = new ArrayList<>();
        List<CompletableFuture<Void>> responses = new ArrayList<>();
        AtomicInteger tokenRequests = new AtomicInteger();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            allowedStates.add(allowed);
            revisions.add(revision);
            CompletableFuture<Void> response = new CompletableFuture<>();
            responses.add(response);
            return response;
        };
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> {
                    tokenRequests.incrementAndGet();
                    return CompletableFuture.completedFuture(credentials());
                }, accessProvider);
        Player player = addVoicePlayer();

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        assertEquals(List.of(true), allowedStates);

        player.addAttachment(plugin).setPermission("mcraftvoice.use", false);
        manager.enforceCurrentPermissions();

        assertEquals(List.of(true, false), allowedStates);
        assertEquals(List.of(1L, 2L), revisions);
        responses.get(0).complete(null);
        server.getScheduler().performOneTick();

        assertEquals(0, tokenRequests.get(), "A late grant acknowledgement must not provision a token.");
        responses.get(1).complete(null);
        server.getScheduler().performOneTick();
        assertTrue(manager.getActivePlayers().isEmpty());
    }


    @Test
    void permissionLossDuringPendingTokenRequestSendsRemoteDenyAndDiscardsLateToken() throws Exception {
        List<Boolean> allowedStates = new ArrayList<>();
        CompletableFuture<VoiceCredentials> tokenResponse = new CompletableFuture<>();
        AtomicInteger tokenRequests = new AtomicInteger();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            allowedStates.add(allowed);
            return CompletableFuture.completedFuture(null);
        };
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> {
                    tokenRequests.incrementAndGet();
                    return tokenResponse;
                }, accessProvider);
        Player player = addVoicePlayer();

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        server.getScheduler().performOneTick();
        assertEquals(1, tokenRequests.get());
        assertEquals(List.of(true), allowedStates);

        player.addAttachment(plugin).setPermission("mcraftvoice.use", false);
        manager.enforceCurrentPermissions();
        assertEquals(List.of(true, false), allowedStates);

        tokenResponse.complete(credentials());
        server.getScheduler().performOneTick();
        assertTrue(manager.getActivePlayers().isEmpty(),
                "A token response completing after permission loss must never activate a session.");
    }


    @Test
    void failsClosedAndReconcilesAnUncertainGrantWithADenial() throws Exception {
        AtomicInteger tokenRequests = new AtomicInteger();
        List<Boolean> allowedStates = new ArrayList<>();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            allowedStates.add(allowed);
            return CompletableFuture.failedFuture(new IllegalStateException("backend unavailable"));
        };
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> {
                    tokenRequests.incrementAndGet();
                    return CompletableFuture.completedFuture(credentials());
                }, accessProvider);
        Player player = addVoicePlayer();

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        server.getScheduler().performOneTick();

        assertEquals(0, tokenRequests.get());
        assertTrue(manager.getActivePlayers().isEmpty());
        assertEquals(List.of(true), allowedStates);

        for (int tick = 0; tick < 110; tick++) server.getScheduler().performOneTick();
        assertEquals(List.of(true, false), allowedStates,
                "An uncertain grant must be followed by a fresh denial before another token can be issued.");
        assertEquals(0, tokenRequests.get());
    }


    @Test
    void revokesRemoteAdmissionWhenPlayerQuits() throws Exception {
        List<Boolean> allowedStates = new ArrayList<>();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            allowedStates.add(allowed);
            return CompletableFuture.completedFuture(null);
        };
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()),
                accessProvider);
        Player player = addVoicePlayer();

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        server.getScheduler().performOneTick();
        server.getScheduler().performOneTick();
        assertEquals(1, manager.getActivePlayers().size());

        manager.onPlayerQuit(player);

        assertTrue(manager.getActivePlayers().isEmpty());
        assertEquals(List.of(true, false), allowedStates);
    }



    @Test
    void retriesRemoteRevocationAfterAccessRevisionPersistenceRecovers() throws Exception {
        List<Boolean> allowedStates = new ArrayList<>();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            allowedStates.add(allowed);
            return CompletableFuture.completedFuture(null);
        };
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()),
                accessProvider);
        Player player = addVoicePlayer();

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        server.getScheduler().performOneTick();
        server.getScheduler().performOneTick();
        assertEquals(List.of(true), allowedStates);

        player.addAttachment(plugin).setPermission("mcraftvoice.use", false);
        Path configFile = plugin.getDataFolder().toPath().resolve("state.yml");
        Files.deleteIfExists(configFile);
        Files.createDirectory(configFile);

        manager.onPlayerQuit(player);
        assertEquals(List.of(true), allowedStates,
                "The plugin must not dispatch a revocation whose revision could not be persisted.");
        // Simulate the player rejoining with permission before the scheduled retry. The old
        // acknowledged grant must not be mistaken for a newer grant that supersedes the denial.
        player.addAttachment(plugin).setPermission("mcraftvoice.use", true);

        Files.delete(configFile);
        for (int tick = 0; tick < 110; tick++) {
            server.getScheduler().performOneTick();
        }
        server.getScheduler().performOneTick();

        assertEquals(List.of(true, false), allowedStates,
                "A failed durable revision allocation must be retried after storage recovers.");
        YamlConfiguration persisted = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        assertEquals(3L, persisted.getLong("voice-chat.access-control.revisions." + player.getUniqueId()),
                "The failed in-memory allocation may consume a revision, but the retried revision must be newer.");
    }

    @Test
    void newerPermissionGrantSupersedesAnInFlightRemoteDenial() throws Exception {
        List<Boolean> allowedStates = new ArrayList<>();
        List<Long> revisions = new ArrayList<>();
        List<CompletableFuture<Void>> responses = new ArrayList<>();
        AtomicInteger tokenRequests = new AtomicInteger();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            allowedStates.add(allowed);
            revisions.add(revision);
            CompletableFuture<Void> response = new CompletableFuture<>();
            responses.add(response);
            return response;
        };
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> {
                    tokenRequests.incrementAndGet();
                    return CompletableFuture.completedFuture(credentials());
                }, accessProvider);
        Player player = addVoicePlayer();
        org.bukkit.permissions.PermissionAttachment attachment = player.addAttachment(plugin);

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        responses.get(0).complete(null);
        server.getScheduler().performOneTick();
        server.getScheduler().performOneTick();
        assertEquals(1, manager.getActivePlayers().size());

        attachment.setPermission("mcraftvoice.use", false);
        manager.enforceCurrentPermissions();
        assertEquals(List.of(true, false), allowedStates);

        attachment.setPermission("mcraftvoice.use", true);
        Thread.sleep(1_600L);
        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));

        assertEquals(List.of(true, false, true), allowedStates);
        assertEquals(List.of(1L, 2L, 3L), revisions);
        responses.get(1).complete(null);
        server.getScheduler().performOneTick();
        assertEquals(1, tokenRequests.get(),
                "A late denial acknowledgement must not cancel or supersede the newer grant.");
        responses.get(2).complete(null);
        server.getScheduler().performOneTick();
        server.getScheduler().performOneTick();
        assertEquals(2, tokenRequests.get());
        assertEquals(1, manager.getActivePlayers().size());
    }

    @Test
    void persistsMonotonicAccessControlRevisionsBeforeReturning() {
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()));
        UUID playerId = UUID.randomUUID();

        assertEquals(1L, manager.allocateAccessRevision(playerId));
        assertEquals(2L, manager.allocateAccessRevision(playerId));

        YamlConfiguration persisted = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        assertEquals(2L, persisted.getLong("voice-chat.access-control.revisions." + playerId));
    }

    @Test
    void doesNotActivateSessionUntilClientRegistersVoiceChannel() throws Exception {
        Player player = addVoicePlayer(false);
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) ->
                        CompletableFuture.completedFuture(credentials()));

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        server.getScheduler().performOneTick();
        assertTrue(manager.getActivePlayers().isEmpty(),
                "A session must not become active when its config packet cannot be delivered.");

        player.getListeningPluginChannels().add(VoiceMessageCodec.CHANNEL);
        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        server.getScheduler().performOneTick();
        assertEquals(1, manager.getActivePlayers().size(),
                "The client must be able to retry after registering its listening channel.");
    }

    @Test
    void rejectsOversizedConfigBeforeActivatingVoiceSession() throws Exception {
        Player player = addVoicePlayer();
        player.addAttachment(plugin).setPermission("mcraftvoice.use", true);
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) ->
                        CompletableFuture.completedFuture(new VoiceCredentials(
                                "wss://livekit.example.net", "minecraft-survival", "x".repeat(33_000))));

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        server.getScheduler().performOneTick();

        assertTrue(manager.getActivePlayers().isEmpty(),
                "A config that cannot fit the protocol frame must never create an active session.");
    }

    @Test
    void reconcilesGrantAgainstOriginalServerAndRoomAfterConfigurationChanges() throws Exception {
        UUID playerId;
        Player player = addVoicePlayer();
        playerId = player.getUniqueId();
        plugin.getConfig().set("voice-chat.session.server-id", "old-server");
        plugin.getConfig().set("voice-chat.session.room", "old-room");
        List<String> calls = new ArrayList<>();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            calls.add(uuid + "|" + serverId + "|" + room + "|" + allowed);
            return CompletableFuture.completedFuture(null);
        };
        VoicePlayerManager original = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()),
                accessProvider);
        original.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        server.getScheduler().performOneTick();
        server.getScheduler().performOneTick();

        YamlConfiguration granted = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        assertEquals(1, granted.getStringList("voice-chat.access-control.remote-allowed-scopes").size());

        plugin.getConfig().set("voice-chat.session.server-id", "new-server");
        plugin.getConfig().set("voice-chat.session.room", "new-room");
        VoicePlayerManager restarted = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()),
                accessProvider);
        restarted.reconcilePendingAccessDenials();
        assertTrue(calls.contains(playerId + "|old-server|old-room|false"),
                "Recovery must revoke the original scope, not the newly configured scope.");
        assertFalse(calls.contains(playerId + "|new-server|new-room|false"));
        server.getScheduler().performOneTick();

        YamlConfiguration reconciled = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        assertTrue(reconciled.getStringList("voice-chat.access-control.remote-allowed-scopes").isEmpty());
    }

    @Test
    void reconcilesMultiplePersistedScopesForTheSamePlayer() throws Exception {
        UUID playerId = UUID.randomUUID();
        YamlConfiguration state = new YamlConfiguration();
        state.set("voice-chat.access-control.remote-allowed-scopes", List.of(
                accessMarker(playerId, "server-a", "room-a", 2L, UUID.randomUUID()),
                accessMarker(playerId, "server-b", "room-b", 4L, UUID.randomUUID())));
        state.save(new File(plugin.getDataFolder(), "state.yml"));
        Map<String, Long> denialRevisions = new HashMap<>();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            assertEquals(playerId, uuid);
            assertFalse(allowed);
            denialRevisions.put(serverId + "|" + room, revision);
            return CompletableFuture.completedFuture(null);
        };

        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()),
                accessProvider);
        manager.reconcilePendingAccessDenials();
        assertEquals(Set.of("server-a|room-a", "server-b|room-b"), denialRevisions.keySet());
        assertTrue(denialRevisions.get("server-a|room-a") > 2L);
        assertTrue(denialRevisions.get("server-b|room-b") > 4L);
        server.getScheduler().performOneTick();

        YamlConfiguration reconciled = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        assertTrue(reconciled.getStringList("voice-chat.access-control.remote-allowed-scopes").isEmpty());
        assertTrue(reconciled.getStringList("voice-chat.access-control.pending-denial-scopes").isEmpty());
    }

    @Test
    void migratesUuidOnlyAccessMarkersWithoutPretendingTheirOriginalScopeIsKnown() throws Exception {
        UUID playerId = UUID.randomUUID();
        plugin.getConfig().set("voice-chat.access-control.remote-allowed-players", List.of(playerId.toString()));
        plugin.saveConfig();
        List<String> deniedScopes = new ArrayList<>();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            deniedScopes.add(serverId + "|" + room);
            return CompletableFuture.completedFuture(null);
        };

        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()),
                accessProvider);
        YamlConfiguration migrated = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        assertEquals(List.of(playerId.toString()),
                migrated.getStringList("voice-chat.access-control.legacy-remote-allowed-player-ids"));
        assertFalse(migrated.contains("voice-chat.access-control.remote-allowed-players"));

        manager.reconcilePendingAccessDenials();
        assertEquals(List.of(plugin.getServerId() + "|" + plugin.getRoomName()), deniedScopes);
        server.getScheduler().performOneTick();
        YamlConfiguration afterAttempt = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        assertEquals(List.of(playerId.toString()),
                afterAttempt.getStringList("voice-chat.access-control.legacy-remote-allowed-player-ids"),
                "The ambiguous legacy marker must remain for operator review.");
    }

    @Test
    void queuesShutdownDenialsAndReconcilesThemOnNextStartupInTheOriginalScope() throws Exception {
        UUID playerId = UUID.randomUUID();
        YamlConfiguration state = new YamlConfiguration();
        state.set("voice-chat.access-control.remote-allowed-scopes",
                List.of(accessMarker(playerId, "persisted-server", "persisted-room", 3L, UUID.randomUUID())));
        state.save(new File(plugin.getDataFolder(), "state.yml"));
        List<String> sentScopes = new ArrayList<>();
        List<Long> sentRevisions = new ArrayList<>();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            assertEquals(playerId, uuid);
            assertFalse(allowed);
            sentScopes.add(serverId + "|" + room);
            sentRevisions.add(revision);
            return CompletableFuture.completedFuture(null);
        };

        plugin.getConfig().set("voice-chat.session.server-id", "current-server");
        plugin.getConfig().set("voice-chat.session.room", "current-room");
        VoicePlayerManager shuttingDown = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()),
                accessProvider);
        shuttingDown.shutdown();

        assertEquals(List.of("persisted-server|persisted-room"), sentScopes);
        assertTrue(sentRevisions.get(0) > 3L,
                "Shutdown revocation must use a revision newer than the persisted grant.");
        YamlConfiguration afterShutdown = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        assertEquals(1, afterShutdown.getStringList("voice-chat.access-control.pending-denial-scopes").size());

        VoicePlayerManager restarted = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()),
                accessProvider);
        restarted.reconcilePendingAccessDenials();
        assertEquals(List.of("persisted-server|persisted-room", "persisted-server|persisted-room"), sentScopes);
        assertTrue(sentRevisions.get(1) > sentRevisions.get(0),
                "Startup reconciliation must allocate a fresh revision after the shutdown attempt.");
        server.getScheduler().performOneTick();

        YamlConfiguration afterReconciliation = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        assertTrue(afterReconciliation.getStringList("voice-chat.access-control.pending-denial-scopes").isEmpty());
        assertTrue(afterReconciliation.getStringList("voice-chat.access-control.remote-allowed-scopes").isEmpty());
    }

    @Test
    void keepsRetryingQuitDenialAfterRejoinUntilANewerGrantIsDispatched() throws Exception {
        List<Boolean> allowedStates = new ArrayList<>();
        AtomicInteger denialAttempts = new AtomicInteger();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            allowedStates.add(allowed);
            if (!allowed && denialAttempts.incrementAndGet() == 1) {
                return CompletableFuture.failedFuture(new IllegalStateException("temporary backend failure"));
            }
            return CompletableFuture.completedFuture(null);
        };
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()),
                accessProvider);
        Player player = addVoicePlayer();

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        server.getScheduler().performOneTick();
        server.getScheduler().performOneTick();
        assertEquals(List.of(true), allowedStates);

        manager.onPlayerQuit(player);
        server.getScheduler().performOneTick();
        assertEquals(List.of(true, false), allowedStates);

        // The simulated player is online and permitted again, but has not requested voice yet.
        for (int tick = 0; tick < 110; tick++) server.getScheduler().performOneTick();

        assertEquals(List.of(true, false, false), allowedStates,
                "A rejoin must not cancel a failed quit denial before a newer grant is dispatched.");
    }

    @Test
    void recoveryAllocatesDenialRevisionAboveEveryPossiblyDispatchedGrant() throws Exception {
        UUID playerId = UUID.randomUUID();
        YamlConfiguration state = new YamlConfiguration();
        state.set("voice-chat.access-control.remote-allowed-scopes",
                List.of(accessMarker(playerId, "server-a", "room-a", 3L, UUID.randomUUID())));
        state.set("voice-chat.access-control.pending-denial-scopes",
                List.of(accessMarker(playerId, "server-a", "room-a", 2L, UUID.randomUUID())));
        state.set("voice-chat.access-control.revisions." + playerId, 3L);
        state.save(new File(plugin.getDataFolder(), "state.yml"));
        List<Long> denialRevisions = new ArrayList<>();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            assertFalse(allowed);
            denialRevisions.add(revision);
            return CompletableFuture.completedFuture(null);
        };

        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()),
                accessProvider);
        manager.reconcilePendingAccessDenials();

        assertEquals(List.of(4L), denialRevisions,
                "Recovery must allocate a denial newer than the latest grant that may have reached the backend.");
        server.getScheduler().performOneTick();
        YamlConfiguration reconciled = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        assertTrue(reconciled.getStringList("voice-chat.access-control.remote-allowed-scopes").isEmpty());
        assertTrue(reconciled.getStringList("voice-chat.access-control.pending-denial-scopes").isEmpty());
    }

    @Test
    void blocksNewGrantUntilRecoveredDenialIsAcknowledged() throws Exception {
        Player player = addVoicePlayer();
        UUID playerId = player.getUniqueId();
        YamlConfiguration state = new YamlConfiguration();
        state.set("voice-chat.access-control.pending-denial-scopes",
                List.of(accessMarker(playerId, plugin.getServerId(), plugin.getRoomName(), 2L, UUID.randomUUID())));
        state.set("voice-chat.access-control.revisions." + playerId, 2L);
        state.save(new File(plugin.getDataFolder(), "state.yml"));
        List<Boolean> allowedStates = new ArrayList<>();
        List<Long> revisions = new ArrayList<>();
        List<CompletableFuture<Void>> responses = new ArrayList<>();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            allowedStates.add(allowed);
            revisions.add(revision);
            if (allowed) return CompletableFuture.completedFuture(null);
            CompletableFuture<Void> response = new CompletableFuture<>();
            responses.add(response);
            return response;
        };
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()),
                accessProvider);
        manager.reconcilePendingAccessDenials();
        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));

        assertEquals(List.of(false), allowedStates,
                "A new grant must remain blocked while the recovered denial is unresolved.");
        assertEquals(List.of(3L), revisions);

        responses.get(0).complete(null);
        server.getScheduler().performOneTick();
        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        assertEquals(List.of(false, true), allowedStates);
        assertEquals(List.of(3L, 4L), revisions);

        server.getScheduler().performOneTick();
        YamlConfiguration reconciled = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "state.yml"));
        assertEquals(1, reconciled.getStringList("voice-chat.access-control.remote-allowed-scopes").size());
        assertTrue(reconciled.getStringList("voice-chat.access-control.pending-denial-scopes").isEmpty());
    }

    @Test
    void refusesToStartWhenDurableStateYamlIsCorrupt() throws Exception {
        Path stateFile = plugin.getDataFolder().toPath().resolve("state.yml");
        String corrupt = "voice-chat: [unclosed";
        Files.writeString(stateFile, corrupt);

        assertThrows(IllegalStateException.class, () -> new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials())));
        assertEquals(corrupt, Files.readString(stateFile),
                "A corrupt state file must be preserved for operator recovery, never silently replaced.");
    }

    @Test
    void keepsNewGrantBlockedUntilRecoveredDenialRetrySucceeds() throws Exception {
        Player player = addVoicePlayer();
        UUID playerId = player.getUniqueId();
        YamlConfiguration state = new YamlConfiguration();
        state.set("voice-chat.access-control.remote-allowed-scopes",
                List.of(accessMarker(playerId, plugin.getServerId(), plugin.getRoomName(), 1L, UUID.randomUUID())));
        state.set("voice-chat.access-control.revisions." + playerId, 1L);
        state.save(new File(plugin.getDataFolder(), "state.yml"));

        List<Boolean> allowedStates = new ArrayList<>();
        List<CompletableFuture<Void>> responses = new ArrayList<>();
        VoiceAccessProvider accessProvider = (uuid, serverId, room, allowed, revision, operationId, reason) -> {
            allowedStates.add(allowed);
            CompletableFuture<Void> response = new CompletableFuture<>();
            responses.add(response);
            return response;
        };
        VoicePlayerManager manager = new VoicePlayerManager(plugin,
                (uuid, username, serverId, room, forceMuted) -> CompletableFuture.completedFuture(credentials()),
                accessProvider);
        manager.reconcilePendingAccessDenials();
        assertEquals(List.of(false), allowedStates);

        responses.get(0).completeExceptionally(new IllegalStateException("temporary backend failure"));
        server.getScheduler().performOneTick();
        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        assertEquals(List.of(false), allowedStates,
                "A failed recovered denial must continue blocking a new grant.");

        for (int tick = 0; tick < 110; tick++) server.getScheduler().performOneTick();
        assertEquals(List.of(false, false), allowedStates,
                "The durable recovered denial must be retried before any new grant.");
        responses.get(1).complete(null);
        server.getScheduler().performOneTick();

        manager.onPluginMessageReceived(VoiceMessageCodec.CHANNEL, player,
                VoiceMessageCodec.encode("enable", new JsonObject()));
        assertEquals(List.of(false, false, true), allowedStates);
        responses.get(2).complete(null);
        server.getScheduler().performOneTick();
        for (int tick = 0; tick < 110; tick++) server.getScheduler().performOneTick();

        assertEquals(List.of(false, false, true), allowedStates,
                "No stale recovered-denial retry may revoke the newer acknowledged grant.");
    }

    private static String accessMarker(UUID playerId, String serverId, String room, long revision, UUID operationId) {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        return playerId + "|" + encoder.encodeToString(serverId.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                + "|" + encoder.encodeToString(room.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                + "|" + revision + "|" + operationId;
    }

    private PlayerMock addVoicePlayer() {
        return addVoicePlayer(true);
    }

    private PlayerMock addVoicePlayer(boolean channelRegistered) {
        PlayerMock player = new PlayerMock(server, "VoicePlayer-" + UUID.randomUUID()) {
            private final Set<String> listeningChannels = new HashSet<>();

            @Override
            public Set<String> getListeningPluginChannels() {
                return listeningChannels;
            }
        };
        server.addPlayer(player);
        if (channelRegistered) player.getListeningPluginChannels().add(VoiceMessageCodec.CHANNEL);
        return player;
    }

    private static VoiceCredentials credentials() {
        return new VoiceCredentials("wss://livekit.example.net", "minecraft-survival", "test.jwt.signature");
    }
}

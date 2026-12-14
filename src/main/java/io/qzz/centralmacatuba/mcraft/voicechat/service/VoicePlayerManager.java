package io.qzz.centralmacatuba.mcraft.voicechat.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.qzz.centralmacatuba.mcraft.voicechat.McraftVoiceChatPlugin;
import io.qzz.centralmacatuba.mcraft.voicechat.protocol.VoiceMessage;
import io.qzz.centralmacatuba.mcraft.voicechat.protocol.VoiceMessageCodec;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.event.player.PlayerUnregisterChannelEvent;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;

public final class VoicePlayerManager implements PluginMessageListener, Listener {
    public record ModerationOperation(UUID playerId, String serverId, String room, boolean muted,
                                      long revision, UUID operationId) { }
    private record AccessMarker(UUID playerId, String serverId, String room, long revision, UUID operationId, String reason) {
        String key() {
            Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
            return playerId + "|" + encoder.encodeToString(serverId.getBytes(StandardCharsets.UTF_8))
                    + "|" + encoder.encodeToString(room.getBytes(StandardCharsets.UTF_8));
        }
        String serialize() {
            Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
            return playerId + "|" + encoder.encodeToString(serverId.getBytes(StandardCharsets.UTF_8))
                    + "|" + encoder.encodeToString(room.getBytes(StandardCharsets.UTF_8))
                    + "|" + revision + "|" + operationId + "|" + reason;
        }
        static AccessMarker parse(String value) {
            String[] fields = value.split("\\|", -1);
            if (fields.length != 5 && fields.length != 6) throw new IllegalArgumentException("Invalid access marker.");
            Base64.Decoder decoder = Base64.getUrlDecoder();
            return new AccessMarker(UUID.fromString(fields[0]),
                    new String(decoder.decode(fields[1]), StandardCharsets.UTF_8),
                    new String(decoder.decode(fields[2]), StandardCharsets.UTF_8),
                    Long.parseLong(fields[3]), UUID.fromString(fields[4]), fields.length == 6 ? fields[5] : "recovery");
        }
    }
    static String moderationScopeKey(UUID playerId, String serverId, String room) {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        return playerId + "|" + encoder.encodeToString(serverId.getBytes(StandardCharsets.UTF_8))
                + "|" + encoder.encodeToString(room.getBytes(StandardCharsets.UTF_8));
    }

    private static final long FAILURE_COOLDOWN_MILLIS = 5_000L;
    private static final long REQUEST_COOLDOWN_MILLIS = 1_500L;
    private static final long MALFORMED_LOG_INTERVAL_MILLIS = 30_000L;
    static final int MAX_NEARBY_PLAYERS = 128;
    private static final String REMOTE_ALLOWED_SCOPES_PATH = "voice-chat.access-control.remote-allowed-scopes";
    private static final String PENDING_DENIAL_SCOPES_PATH = "voice-chat.access-control.pending-denial-scopes";
    private static final String LEGACY_REMOTE_ALLOWED_PLAYERS_PATH =
            "voice-chat.access-control.legacy-remote-allowed-player-ids";
    private static final String LEGACY_PENDING_DENIALS_PATH =
            "voice-chat.access-control.legacy-pending-denial-player-ids";
    private static final String LEGACY_REMOTE_ALLOWED_SOURCE_PATH =
            "voice-chat.access-control.remote-allowed-players";
    private static final String LEGACY_PENDING_DENIALS_SOURCE_PATH =
            "voice-chat.access-control.pending-denials";
    private static final String PENDING_MODERATION_OPERATIONS_PATH = "voice-chat.moderation.pending-operations";
    private final McraftVoiceChatPlugin plugin;
    private VoiceTokenProvider tokenProvider;
    private final VoiceAccessProvider accessProvider;
    private VoiceModerationProvider moderationProvider;
    private final YamlConfiguration stateConfig;
    private final Map<UUID, Player> activePlayers = new HashMap<>();
    private final Map<UUID, Long> pendingRequests = new HashMap<>();
    private final Map<UUID, Long> failedRequestCooldowns = new HashMap<>();
    private final Map<UUID, Long> requestCooldowns = new HashMap<>();
    private final Map<UUID, Long> malformedLogTimes = new HashMap<>();
    private final Map<UUID, String> lastNearbyPayloads = new HashMap<>();
    private final Set<UUID> forceMuted = new HashSet<>();
    private final Set<String> recoveryBlockedAccessScopes = new HashSet<>();
    private final Set<String> recoveryBlockedLegacyPlayers = new HashSet<>();
    private final Map<UUID, Boolean> remotePermissionStates = new HashMap<>();
    private final Map<UUID, Boolean> pendingPermissionStates = new HashMap<>();
    private final Map<UUID, Long> latestPermissionRevisions = new HashMap<>();
    private final Map<UUID, Long> permissionRetryAfter = new HashMap<>();
    private final Map<UUID, Integer> permissionRetryAttempts = new HashMap<>();
    private final Map<String, Integer> recoveredAccessRetryAttempts = new HashMap<>();
    private final Map<String, Integer> moderationRetryAttempts = new HashMap<>();
    private final AtomicLong requestSequence = new AtomicLong();

    public VoicePlayerManager(McraftVoiceChatPlugin plugin, VoiceTokenProvider tokenProvider) {
        this(plugin, tokenProvider, null);
    }

    public VoicePlayerManager(McraftVoiceChatPlugin plugin, VoiceTokenProvider tokenProvider,
                              VoiceAccessProvider accessProvider) {
        this.plugin = plugin;
        this.tokenProvider = tokenProvider;
        this.accessProvider = accessProvider;
        this.stateConfig = loadStateConfig(new File(plugin.getDataFolder(), "state.yml"));
        migrateLegacyState();
        validatePersistedState();
        for (String value : stateConfig.getStringList(scopedMutedPlayersPath())) {
            forceMuted.add(UUID.fromString(value));
        }
    }

    private void validatePersistedState() {
        validateRevisionSection("voice-chat.access-control.revisions");
        validateRevisionSection("voice-chat.moderation.revisions");
        validateAccessMarkerList(REMOTE_ALLOWED_SCOPES_PATH);
        validateAccessMarkerList(PENDING_DENIAL_SCOPES_PATH);
        validateUuidList(LEGACY_REMOTE_ALLOWED_PLAYERS_PATH);
        validateUuidList(LEGACY_PENDING_DENIALS_PATH);
        validateMutedPlayers();
        var operations = stateConfig.getConfigurationSection(PENDING_MODERATION_OPERATIONS_PATH);
        if (operations == null) {
            if (stateConfig.contains(PENDING_MODERATION_OPERATIONS_PATH)) throw new IllegalStateException(
                    "Corrupt pending moderation state; refusing startup and preserving state.yml.");
            return;
        }
        for (String key : operations.getKeys(false)) {
            var operation = operations.getConfigurationSection(key);
            if (operation == null) throw new IllegalStateException(
                    "Corrupt pending moderation state; refusing startup and preserving state.yml.");
            try {
                UUID playerId = UUID.fromString(operation.getString("player-id", ""));
                UUID.fromString(operation.getString("operation-id", ""));
                String serverId = operation.getString("server-id", "");
                String room = operation.getString("room", "");
                Object muted = operation.get("muted");
                long revision = exactNonNegativeLong(operation.get("revision"), "moderation operation revision");
                if (playerId == null || serverId.isBlank() || room.isBlank()
                        || !(muted instanceof Boolean) || revision < 1) {
                    throw new IllegalArgumentException("Invalid pending moderation operation fields.");
                }
            } catch (RuntimeException exception) {
                throw new IllegalStateException(
                        "Corrupt pending moderation state; refusing startup and preserving state.yml.", exception);
            }
        }
    }

    private static void validateMuteMirror(String mutePath, Set<String> mutedPlayers) {
        for (String value : mutedPlayers) {
            try {
                UUID.fromString(value);
            } catch (IllegalArgumentException exception) {
                throw new IllegalStateException(
                        "Corrupt persisted mute mirror at " + mutePath + "; refusing to rewrite it.",
                        exception);
            }
        }
    }

    private void validateMutedPlayers() {
        // The persisted mute mirror is deny-only policy: an invalid entry must
        // refuse startup (preserving state.yml) instead of silently unmuting.
        validateUuidList(scopedMutedPlayersPath());
        var scopes = stateConfig.getConfigurationSection("voice-chat.moderation.scopes");
        if (scopes == null) {
            if (stateConfig.contains("voice-chat.moderation.scopes")) throw new IllegalStateException(
                    "Corrupt voice moderation scope state; refusing startup and preserving state.yml.");
            return;
        }
        for (String scope : scopes.getKeys(false)) {
            String path = "voice-chat.moderation.scopes." + scope + ".muted-players";
            if (stateConfig.contains(path)) validateUuidList(path);
        }
    }

    private void validateRevisionSection(String path) {
        var revisions = stateConfig.getConfigurationSection(path);
        if (revisions == null) {
            if (stateConfig.contains(path)) throw new IllegalStateException(
                    "Corrupt voice revision state at " + path + "; refusing startup.");
            return;
        }
        for (String key : revisions.getKeys(false)) {
            exactNonNegativeLong(revisions.get(key), path + "." + key);
        }
    }

    private void validateAccessMarkerList(String path) {
        Object raw = stateConfig.get(path);
        if (raw == null) return;
        if (!(raw instanceof List<?> values)) throw new IllegalStateException(
                "Corrupt voice access recovery state at " + path + "; refusing startup.");
        for (Object value : values) {
            if (!(value instanceof String serialized)) throw new IllegalStateException(
                    "Corrupt voice access recovery marker at " + path + "; refusing startup.");
            try {
                AccessMarker marker = AccessMarker.parse(serialized);
                if (marker.revision() < 1 || marker.serverId().isBlank() || marker.room().isBlank()
                        || marker.reason() == null || !marker.reason().matches("[a-z0-9-]{1,64}")) {
                    throw new IllegalArgumentException("Invalid access marker fields.");
                }
            } catch (RuntimeException exception) {
                throw new IllegalStateException(
                        "Corrupt voice access recovery marker at " + path + "; refusing startup.", exception);
            }
        }
    }

    private void validateUuidList(String path) {
        Object raw = stateConfig.get(path);
        if (raw == null) return;
        if (!(raw instanceof List<?> values)) throw new IllegalStateException(
                "Corrupt voice recovery state at " + path + "; refusing startup.");
        for (Object value : values) {
            if (!(value instanceof String serialized)) throw new IllegalStateException(
                    "Corrupt voice recovery state at " + path + "; refusing startup.");
            try { UUID.fromString(serialized); }
            catch (IllegalArgumentException exception) {
                throw new IllegalStateException(
                        "Corrupt voice recovery state at " + path + "; refusing startup.", exception);
            }
        }
    }

    private static long exactNonNegativeLong(Object value, String label) {
        if (!(value instanceof Number number)) throw new IllegalStateException(
                "Corrupt " + label + "; expected a non-negative integer.");
        try {
            long parsed = new BigDecimal(number.toString()).longValueExact();
            if (parsed < 0) throw new ArithmeticException("negative");
            return parsed;
        } catch (NumberFormatException | ArithmeticException exception) {
            throw new IllegalStateException("Corrupt " + label + "; expected a non-negative integer.", exception);
        }
    }

    private static YamlConfiguration loadStateConfig(File file) {
        if (!file.exists()) return new YamlConfiguration();
        YamlConfiguration configuration = new YamlConfiguration();
        try {
            configuration.load(file);
            return configuration;
        } catch (IOException | InvalidConfigurationException exception) {
            throw new IllegalStateException("Could not read durable voice state from " + file + ".", exception);
        }
    }

    /** Supplies the moderation provider before replaying durable pending operations. */
    public void setModerationProvider(VoiceModerationProvider moderationProvider) {
        this.moderationProvider = moderationProvider;
    }

    /** Supplies the token provider after startup recovery has run. */
    public void setTokenProvider(VoiceTokenProvider tokenProvider) {
        this.tokenProvider = tokenProvider;
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!VoiceMessageCodec.CHANNEL.equals(channel)) return;
        final VoiceMessage decoded;
        try {
            decoded = VoiceMessageCodec.decode(message);
        } catch (IOException exception) {
            long now = System.currentTimeMillis();
            long previous = malformedLogTimes.getOrDefault(player.getUniqueId(), 0L);
            if (now - previous >= MALFORMED_LOG_INTERVAL_MILLIS) {
                malformedLogTimes.put(player.getUniqueId(), now);
                plugin.getLogger().warning("Rejected malformed voice protocol message from " + player.getUniqueId()
                        + "; further malformed messages from this player are rate-limited.");
            }
            return;
        }
        switch (decoded.action()) {
            case "enable" -> enable(player);
            case "disable" -> disable(player.getUniqueId());
            default -> {
                String safeAction = decoded.action().replaceAll("[^A-Za-z0-9_.-]", "_");
                if (safeAction.length() > 32) safeAction = safeAction.substring(0, 32);
                plugin.getLogger().fine("Ignoring unsupported client voice action: " + safeAction);
            }
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (accessProvider != null && !player.hasPermission("mcraftvoice.use")) {
            syncPermissionState(player.getUniqueId(), false, null, player.getName(), false, "permission-missing");
        }
        Bukkit.getScheduler().runTask(plugin, () -> announceAvailable(player));
    }

    @EventHandler
    public void onChannelRegistered(PlayerRegisterChannelEvent event) {
        if (VoiceMessageCodec.CHANNEL.equals(event.getChannel())) announceAvailable(event.getPlayer());
    }

    @EventHandler
    public void onChannelUnregistered(PlayerUnregisterChannelEvent event) {
        if (VoiceMessageCodec.CHANNEL.equals(event.getChannel())) disable(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        onPlayerQuit(event.getPlayer());
    }

    void onPlayerQuit(Player player) {
        UUID playerId = player.getUniqueId();
        // Voice admission is tied to an online Paper session; prevent stale LiveKit reconnects after quit.
        if (accessProvider != null) {
            syncPermissionState(playerId, false, null, player.getName(), false, "player-quit");
        }
        disable(playerId);
        failedRequestCooldowns.remove(playerId);
        requestCooldowns.remove(playerId);
        malformedLogTimes.remove(playerId);
        lastNearbyPayloads.remove(playerId);
        // Persisted moderation policy intentionally survives disconnects.
    }

    public void announceAvailable(Player player) {
        if (player.isOnline() && player.getListeningPluginChannels().contains(VoiceMessageCodec.CHANNEL)) {
            send(player, "available", new JsonObject());
        }
    }

    private void enable(Player player) {
        UUID playerId = player.getUniqueId();
        if (activePlayers.containsKey(playerId) || pendingRequests.containsKey(playerId)) return;
        if (accessProvider != null && hasPendingAccessDenial(playerId, plugin.getServerId(), plugin.getRoomName())) {
            plugin.getLogger().fine("Deferring voice admission until the previous remote denial is confirmed for "
                    + playerId + ".");
            return;
        }
        if (hasPendingModerationOperation(playerId, plugin.getServerId(), plugin.getRoomName())) {
            plugin.getLogger().fine("Deferring voice admission while moderation is pending for " + playerId + ".");
            return;
        }
        if (!player.hasPermission("mcraftvoice.use")) return;
        long now = System.currentTimeMillis();
        Long cooldownUntil = failedRequestCooldowns.get(playerId);
        if (cooldownUntil != null && cooldownUntil > now) return;
        Long lastRequestAt = requestCooldowns.get(playerId);
        if (lastRequestAt != null && now - lastRequestAt < REQUEST_COOLDOWN_MILLIS) return;

        requestCooldowns.put(playerId, now);
        long requestId = requestSequence.incrementAndGet();
        String playerName = player.getName();
        pendingRequests.put(playerId, requestId);
        boolean requestedForceMuted = forceMuted.contains(playerId);
        if (accessProvider != null && !Boolean.TRUE.equals(remotePermissionStates.get(playerId))) {
            syncPermissionState(player.getUniqueId(), true, requestId, playerName, requestedForceMuted, "permission-granted");
        } else {
            requestCredentials(playerId, playerName, requestId, requestedForceMuted);
        }
    }

    private void requestCredentials(UUID playerId, String playerName, long requestId, boolean requestedForceMuted) {
        tokenProvider.createSession(playerId, playerName, plugin.getServerId(), plugin.getRoomName(),
                        requestedForceMuted)
                .whenComplete((credentials, error) -> {
                    if (!plugin.isEnabled()) return;
                    try {
                        Bukkit.getScheduler().runTask(plugin, () -> completeEnable(
                                playerId, requestId, playerName, requestedForceMuted, credentials, error));
                    } catch (IllegalPluginAccessException ignored) {
                        // Plugin disabled while the asynchronous request was completing.
                    }
                });
    }

    private void completeEnable(UUID playerId, long requestId, String playerName, boolean requestedForceMuted,
                                VoiceCredentials credentials, Throwable error) {
        if (!Long.valueOf(requestId).equals(pendingRequests.get(playerId))) return;
        if (hasPendingModerationOperation(playerId, plugin.getServerId(), plugin.getRoomName())) {
            pendingRequests.remove(playerId);
            failedRequestCooldowns.put(playerId, System.currentTimeMillis() + FAILURE_COOLDOWN_MILLIS);
            plugin.getLogger().fine("Deferring voice token delivery while moderation is pending for " + playerId + ".");
            return;
        }
        if (accessProvider != null && hasPendingAccessDenial(playerId, plugin.getServerId(), plugin.getRoomName())) {
            pendingRequests.remove(playerId);
            failedRequestCooldowns.put(playerId, System.currentTimeMillis() + FAILURE_COOLDOWN_MILLIS);
            return;
        }
        boolean currentForceMuted = forceMuted.contains(playerId);
        if (currentForceMuted != requestedForceMuted) {
            requestCredentials(playerId, playerName, requestId, currentForceMuted);
            return;
        }
        pendingRequests.remove(playerId);
        if (error != null) {
            failedRequestCooldowns.put(playerId, System.currentTimeMillis() + FAILURE_COOLDOWN_MILLIS);
            plugin.getLogger().log(Level.WARNING, "Could not provision voice session for " + playerName, error);
            return;
        }
        Player onlinePlayer = Bukkit.getPlayer(playerId);
        if (onlinePlayer == null || !onlinePlayer.isOnline()) return;
        // Permission may have been revoked while the asynchronous token request was pending.
        // Re-check on the server thread immediately before activating the session or sending its token.
        if (!onlinePlayer.hasPermission("mcraftvoice.use")) return;
        final byte[] configPacket;
        try {
            // Validate the complete serialized message before marking this player active.
            // A valid HTTP/JWT response can still exceed the protocol's signed-i16 JSON limit.
            configPacket = VoiceMessageCodec.encode("config", createClientConfig(onlinePlayer, credentials));
        } catch (IOException exception) {
            failedRequestCooldowns.put(playerId, System.currentTimeMillis() + FAILURE_COOLDOWN_MILLIS);
            plugin.getLogger().log(Level.WARNING,
                    "Voice session config exceeds the client protocol limits for " + playerName, exception);
            return;
        }
        if (!onlinePlayer.getListeningPluginChannels().contains(VoiceMessageCodec.CHANNEL)) {
            requestCooldowns.remove(playerId);
            return;
        }
        failedRequestCooldowns.remove(playerId);
        if (!sendEncoded(onlinePlayer, configPacket)) {
            failedRequestCooldowns.put(playerId, System.currentTimeMillis() + FAILURE_COOLDOWN_MILLIS);
            return;
        }
        activePlayers.put(playerId, onlinePlayer);
        lastNearbyPayloads.remove(playerId);
    }

    private JsonObject createClientConfig(Player player, VoiceCredentials credentials) {
        JsonObject config = new JsonObject();
        config.addProperty("url", credentials.url());
        config.addProperty("room", credentials.room());
        config.addProperty("token", credentials.token());
        config.addProperty("identity", player.getUniqueId().toString());
        config.addProperty("hearingRange", plugin.getHearingRange());
        config.addProperty("moderated", plugin.isModerated());
        return config;
    }

    public void disable(UUID playerId) {
        pendingRequests.remove(playerId);
        activePlayers.remove(playerId);
        lastNearbyPayloads.remove(playerId);
    }

    /**
     * Re-checks permissions on the server thread. Permission plugins may revoke access
     * while a player is already connected and subscribed to the voice channel.
     */
    public void enforceCurrentPermissions() {
        for (Player player : new ArrayList<>(activePlayers.values())) {
            if (!player.isOnline() || !player.hasPermission("mcraftvoice.use")) {
                // Drop local state immediately; the remote admission update is asynchronous.
                disable(player.getUniqueId());
                if (player.isOnline()) {
                    syncPermissionState(player.getUniqueId(), false, null, player.getName(), false, "permission-revoked");
                }
            }
        }
        for (Map.Entry<UUID, Long> pending : new ArrayList<>(pendingRequests.entrySet())) {
            Player player = Bukkit.getPlayer(pending.getKey());
            if (player == null || !player.isOnline() || !player.hasPermission("mcraftvoice.use")) {
                pendingRequests.remove(pending.getKey(), pending.getValue());
                if (player != null && player.isOnline()) {
                    syncPermissionState(player.getUniqueId(), false, null, player.getName(), false, "permission-revoked");
                }
            }
        }
        if (accessProvider != null) {
            // Also synchronize players who have no active voice session, and retry failed revocations.
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (!player.hasPermission("mcraftvoice.use")) {
                    syncPermissionState(player.getUniqueId(), false, null, player.getName(), false, "permission-missing");
                }
            }
        }
    }

    /**
     * Persists and sends the Paper permission-source state before issuing a token or after
     * access is revoked. Backend revisions fence late/out-of-order requests.
     */
    private void syncPermissionState(UUID playerId, boolean allowed, Long pendingRequestId,
                                     String playerName, boolean requestedForceMuted, String reason) {
        if (accessProvider == null) {
            if (pendingRequestId != null) {
                requestCredentials(playerId, playerName, pendingRequestId, requestedForceMuted);
            }
            return;
        }
        Boolean pendingState = pendingPermissionStates.get(playerId);
        if (allowed && Boolean.TRUE.equals(remotePermissionStates.get(playerId)) && pendingState == null) {
            if (pendingRequestId != null) {
                requestCredentials(playerId, playerName, pendingRequestId, requestedForceMuted);
            }
            return;
        }
        if (!allowed && Boolean.FALSE.equals(remotePermissionStates.get(playerId)) && pendingState == null
                && findPendingDenial(new AccessMarker(playerId, plugin.getServerId(), plugin.getRoomName(),
                        0L, new UUID(0L, 0L), "recovery")) == null) return;
        if (!allowed && Boolean.FALSE.equals(pendingState)) return;
        Long retryAt = permissionRetryAfter.get(playerId);
        if (!allowed && !Boolean.TRUE.equals(pendingState)
                && retryAt != null && retryAt > System.currentTimeMillis()) return;

        String serverId = plugin.getServerId();
        String room = plugin.getRoomName();
        if (!allowed) {
            // A previous true value may describe an older session. Once a denial is requested,
            // treat remote state as unknown until the denial is durably acknowledged.
            remotePermissionStates.remove(playerId);
        }
        final long revision;
        try {
            revision = allocateAccessRevision(playerId);
        } catch (RuntimeException exception) {
            plugin.getLogger().log(Level.SEVERE,
                    "Could not persist remote voice access revision for " + playerId + "; refusing access sync.",
                    exception);
            if (!allowed && exception.getCause() instanceof IOException) {
                permissionRetryAfter.put(playerId, System.currentTimeMillis() + FAILURE_COOLDOWN_MILLIS);
                schedulePermissionRetry(playerId, playerName);
            }
            if (pendingRequestId != null && Long.valueOf(pendingRequestId).equals(pendingRequests.get(playerId))) {
                pendingRequests.remove(playerId);
                failedRequestCooldowns.put(playerId, System.currentTimeMillis() + FAILURE_COOLDOWN_MILLIS);
            }
            return;
        }

        UUID operationId = UUID.randomUUID();
        AccessMarker marker = new AccessMarker(playerId, serverId, room, revision, operationId, reason);
        try {
            // Persist the original server/room scope before dispatch so recovery never targets new config by mistake.
            persistRemoteAccessMarkers(marker, allowed, false);
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE,
                    "Could not persist remote voice access recovery state for " + playerId + "; refusing access sync.",
                    exception);
            if (!allowed) {
                permissionRetryAfter.put(playerId, System.currentTimeMillis() + FAILURE_COOLDOWN_MILLIS);
                schedulePermissionRetry(playerId, playerName);
            }
            if (pendingRequestId != null && Long.valueOf(pendingRequestId).equals(pendingRequests.get(playerId))) {
                pendingRequests.remove(playerId);
                failedRequestCooldowns.put(playerId, System.currentTimeMillis() + FAILURE_COOLDOWN_MILLIS);
            }
            return;
        }

        // A dispatched change makes the previous acknowledgement stale until this revision succeeds.
        remotePermissionStates.remove(playerId);
        pendingPermissionStates.put(playerId, allowed);
        latestPermissionRevisions.put(playerId, revision);
        final java.util.concurrent.CompletableFuture<Void> request;
        try {
            request = accessProvider.setPermissionAllowed(playerId, serverId, room, allowed, revision, operationId, reason);
        } catch (RuntimeException exception) {
            completePermissionSync(playerId, allowed, marker, pendingRequestId, playerName,
                    requestedForceMuted, exception);
            return;
        }
        if (request == null) {
            completePermissionSync(playerId, allowed, marker, pendingRequestId, playerName,
                    requestedForceMuted, new IllegalStateException("Access-control provider returned no future."));
            return;
        }
        request.whenComplete((ignored, error) -> {
            if (!plugin.isEnabled()) return;
            try {
                Bukkit.getScheduler().runTask(plugin, () -> completePermissionSync(
                        playerId, allowed, marker, pendingRequestId, playerName,
                        requestedForceMuted, error));
            } catch (IllegalPluginAccessException ignoredException) {
                // Plugin disabled while the access-control request was completing.
            }
        });
    }

    private void completePermissionSync(UUID playerId, boolean allowed, AccessMarker marker, Long pendingRequestId,
                                        String playerName, boolean requestedForceMuted, Throwable error) {
        long revision = marker.revision();
        if (!Long.valueOf(revision).equals(latestPermissionRevisions.get(playerId))) return;
        latestPermissionRevisions.remove(playerId);
        pendingPermissionStates.remove(playerId);
        if (error != null) {
            // A failed grant is also an unknown remote outcome: the backend may have accepted it
            // before the connection failed. Keep this scope blocked until denial recovery completes.
            recoveryBlockedAccessScopes.add(marker.key());
            if (VoiceBackendHttpException.isRetryable(error)) {
                permissionRetryAfter.put(playerId, System.currentTimeMillis() + FAILURE_COOLDOWN_MILLIS);
                schedulePermissionRetry(playerId, playerName);
            } else {
                plugin.getLogger().severe("Permanent HTTP failure while synchronizing voice access for "
                        + playerId + "; durable recovery state remains pending and admission stays blocked.");
            }
            plugin.getLogger().log(Level.WARNING,
                    "Remote voice access state could not be synchronized for " + playerId, error);
            if (pendingRequestId != null && pendingRequestId.equals(pendingRequests.get(playerId))) {
                pendingRequests.remove(playerId);
                failedRequestCooldowns.put(playerId, System.currentTimeMillis() + FAILURE_COOLDOWN_MILLIS);
            }
            return;
        }

        try {
            // Keep a durable record of possible remote grants; clear it only after a confirmed denial.
            persistRemoteAccessMarkers(marker, allowed, true);
            if (!allowed && findPendingDenial(marker) == null
                    && !readAccessMarkers(REMOTE_ALLOWED_SCOPES_PATH).containsKey(marker.key())) {
                recoveryBlockedAccessScopes.remove(marker.key());
            }
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE,
                    "Could not persist remote voice access acknowledgement for " + playerId + ".", exception);
            if (!allowed) {
                permissionRetryAfter.put(playerId, System.currentTimeMillis() + FAILURE_COOLDOWN_MILLIS);
                schedulePermissionRetry(playerId, playerName);
                return;
            }
            // The pre-dispatch grant marker remains durable, so startup reconciliation is still safe.
        }
        Player currentlyOnline = Bukkit.getPlayer(playerId);
        if (allowed || (currentlyOnline != null && currentlyOnline.isOnline())) {
            remotePermissionStates.put(playerId, allowed);
        } else {
            remotePermissionStates.remove(playerId);
        }
        permissionRetryAfter.remove(playerId);
        permissionRetryAttempts.remove(playerId);
        if (pendingRequestId == null || !pendingRequestId.equals(pendingRequests.get(playerId))) return;

        Player onlinePlayer = Bukkit.getPlayer(playerId);
        if (onlinePlayer == null || !onlinePlayer.isOnline()) {
            pendingRequests.remove(playerId);
            return;
        }
        if (!onlinePlayer.hasPermission("mcraftvoice.use")) {
            pendingRequests.remove(playerId);
            syncPermissionState(playerId, false, null, playerName, false, "permission-revoked");
            return;
        }
        requestCredentials(playerId, playerName, pendingRequestId, requestedForceMuted);
    }

    private void schedulePermissionRetry(UUID playerId, String playerName) {
        int attempt = permissionRetryAttempts.merge(playerId, 1, Integer::sum);
        if (attempt > 8) {
            plugin.getLogger().severe("Remote voice access synchronization retry limit reached for " + playerId
                    + "; the durable denial/recovery state remains pending and voice admission stays blocked.");
            return;
        }
        long multiplier = 1L << Math.min(attempt - 1, 6);
        long retryDelayMillis = Math.min(300_000L, FAILURE_COOLDOWN_MILLIS * multiplier);
        permissionRetryAfter.put(playerId, System.currentTimeMillis() + retryDelayMillis);
        try {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!plugin.isEnabled()) return;
                Player onlinePlayer = Bukkit.getPlayer(playerId);
                if (onlinePlayer != null && onlinePlayer.isOnline()
                        && onlinePlayer.hasPermission("mcraftvoice.use")
                        && (Boolean.TRUE.equals(pendingPermissionStates.get(playerId))
                        || Boolean.TRUE.equals(remotePermissionStates.get(playerId)))) {
                    // Stop retrying only after a newer grant has actually been dispatched or confirmed.
                    permissionRetryAfter.remove(playerId);
                    permissionRetryAttempts.remove(playerId);
                    return;
                }
                // The scheduled delay is the retry cooldown; clear the wall-clock guard before retrying.
                permissionRetryAfter.remove(playerId);
                syncPermissionState(playerId, false, null, playerName, false, "permission-sync-retry");
            }, (retryDelayMillis + 49L) / 50L + 2L);
        } catch (IllegalPluginAccessException ignored) {
            // Plugin disabled before the retry could be scheduled.
        }
    }

    public void sendNearby(Player player, JsonArray nearbyPlayers, JsonArray mutedIdentities) {
        if (!activePlayers.containsKey(player.getUniqueId())) return;
        // Keep the proximity update bounded even if a crowded room or unusually long names
        // produce a payload larger than the signed-i16 pstring limit.
        Set<String> mutedIds = new HashSet<>();
        for (int i = 0; i < mutedIdentities.size(); i++) {
            mutedIds.add(mutedIdentities.get(i).getAsString());
        }
        JsonArray boundedNearby = new JsonArray();
        JsonArray boundedMuted = new JsonArray();
        for (int i = 0; i < Math.min(nearbyPlayers.size(), MAX_NEARBY_PLAYERS); i++) {
            JsonObject entry = nearbyPlayers.get(i).getAsJsonObject();
            boundedNearby.add(entry);
            String identity = entry.get("identity").getAsString();
            if (mutedIds.contains(identity)) boundedMuted.add(identity);
        }

        boolean retry;
        do {
            retry = false;
            JsonObject boundedPayload = new JsonObject();
            boundedPayload.add("players", boundedNearby);
            boundedPayload.add("forceMuted", boundedMuted);
            String boundedSerialized = boundedPayload.toString();
            if (!boundedSerialized.equals(lastNearbyPayloads.get(player.getUniqueId()))) {
                byte[] encoded = null;
                try {
                    encoded = VoiceMessageCodec.encode("nearby", boundedPayload);
                } catch (IOException tooLarge) {
                    if (boundedNearby.isEmpty()) {
                        plugin.getLogger().warning(
                                "Could not encode an empty voice proximity update within the protocol limit.");
                    } else {
                        String removedIdentity = boundedNearby.get(boundedNearby.size() - 1)
                                .getAsJsonObject().get("identity").getAsString();
                        boundedNearby.remove(boundedNearby.size() - 1);
                        for (int i = boundedMuted.size() - 1; i >= 0; i--) {
                            if (removedIdentity.equals(boundedMuted.get(i).getAsString())) {
                                boundedMuted.remove(i);
                                break;
                            }
                        }
                        retry = true;
                    }
                }
                if (encoded != null && sendEncoded(player, encoded)) {
                    // Cache only after encoding and delivery succeed; failed sends remain retryable.
                    lastNearbyPayloads.put(player.getUniqueId(), boundedSerialized);
                }
            }
        } while (retry);
    }

    public Collection<Player> getActivePlayers() {
        return new ArrayList<>(activePlayers.values());
    }

    public boolean isForceMuted(UUID playerId) {
        return forceMuted.contains(playerId);
    }

    /**
     * Persists the moderation operation before dispatch. A mute is mirrored as a local deny
     * immediately; an unmute keeps the deny until the backend confirms the same operation.
     */
    public ModerationOperation prepareModerationOperation(UUID playerId, String serverId, String room,
                                                          boolean muted) throws IOException {
        String revisionPath = "voice-chat.moderation.revisions." + playerId;
        String operationKey = moderationScopeKey(playerId, serverId, room);
        String operationPath = PENDING_MODERATION_OPERATIONS_PATH + "." + operationKey;
        String mutePath = scopedMutedPlayersPath(serverId, room);
        long current = stateConfig.getLong(revisionPath, 0L);
        if (current == Long.MAX_VALUE) {
            throw new IllegalStateException("Moderation revision counter is exhausted for this player.");
        }
        long revision = current + 1L;
        UUID operationId = UUID.randomUUID();
        Object previousRevision = stateConfig.get(revisionPath);
        Map<String, Object> previousOperation = snapshotSection(operationPath);
        Object previousMuteMirror = stateConfig.get(mutePath);

        stateConfig.set(revisionPath, revision);
        stateConfig.set(operationPath, null);
        stateConfig.createSection(operationPath, Map.of(
                "player-id", playerId.toString(),
                "server-id", serverId,
                "room", room,
                "muted", muted,
                "revision", revision,
                "operation-id", operationId.toString()));
        if (muted) {
            Set<String> mutedPlayers = new HashSet<>(stateConfig.getStringList(mutePath));
            validateMuteMirror(mutePath, mutedPlayers);
            mutedPlayers.add(playerId.toString());
            stateConfig.set(mutePath, mutedPlayers.stream().sorted().toList());
        }
        try {
            saveStateAtomically();
        } catch (IOException exception) {
            stateConfig.set(revisionPath, previousRevision);
            restoreSection(operationPath, previousOperation);
            stateConfig.set(mutePath, previousMuteMirror);
            throw exception;
        }

        moderationRetryAttempts.remove(operationKey);
        if (muted && isCurrentModerationScope(serverId, room)) {
            forceMuted.add(playerId);
            lastNearbyPayloads.clear();
        }
        return new ModerationOperation(playerId, serverId, room, muted, revision, operationId);
    }

    /**
     * Finalizes only the exact operation currently stored in the durable outbox. A late
     * completion from an older queued mutation cannot overwrite a newer local policy.
     */
    public boolean completeModerationOperation(ModerationOperation operation) throws IOException {
        String operationPath = PENDING_MODERATION_OPERATIONS_PATH + "."
                + moderationScopeKey(operation.playerId(), operation.serverId(), operation.room());
        var pending = stateConfig.getConfigurationSection(operationPath);
        if (pending == null
                || pending.getLong("revision", -1L) != operation.revision()
                || !operation.operationId().toString().equals(pending.getString("operation-id"))
                || !operation.serverId().equals(pending.getString("server-id"))
                || !operation.room().equals(pending.getString("room"))
                || pending.getBoolean("muted") != operation.muted()) {
            return false;
        }

        String mutePath = scopedMutedPlayersPath(operation.serverId(), operation.room());
        Object previousMuteMirror = stateConfig.get(mutePath);
        Map<String, Object> previousOperation = snapshotSection(operationPath);
        Set<String> mutedPlayers = new HashSet<>(stateConfig.getStringList(mutePath));
        validateMuteMirror(mutePath, mutedPlayers);
        if (operation.muted()) mutedPlayers.add(operation.playerId().toString());
        else mutedPlayers.remove(operation.playerId().toString());
        stateConfig.set(mutePath, mutedPlayers.stream().sorted().toList());
        stateConfig.set(operationPath, null);
        try {
            saveStateAtomically();
        } catch (IOException exception) {
            stateConfig.set(mutePath, previousMuteMirror);
            restoreSection(operationPath, previousOperation);
            throw exception;
        }

        if (isCurrentModerationScope(operation.serverId(), operation.room())) {
            forceMuted.clear();
            for (String value : mutedPlayers) forceMuted.add(UUID.fromString(value));
            lastNearbyPayloads.clear();
        }
        moderationRetryAttempts.remove(moderationScopeKey(
                operation.playerId(), operation.serverId(), operation.room()));
        return true;
    }

    /** Replays durable mute/unmute operations left incomplete by a timeout or process shutdown. */
    public void reconcilePendingModerationOperations() {
        if (moderationProvider == null) return;
        var pendingOperations = stateConfig.getConfigurationSection(PENDING_MODERATION_OPERATIONS_PATH);
        if (pendingOperations == null) return;
        for (String operationKey : pendingOperations.getKeys(false)) {
            try {
                var pending = pendingOperations.getConfigurationSection(operationKey);
                if (pending == null) continue;
                String playerIdValue = pending.getString("player-id");
                UUID playerId = playerIdValue == null
                        ? UUID.fromString(operationKey)
                        : UUID.fromString(playerIdValue);
                ModerationOperation operation = new ModerationOperation(
                        playerId,
                        pending.getString("server-id", ""),
                        pending.getString("room", ""),
                        pending.getBoolean("muted"),
                        pending.getLong("revision", -1L),
                        UUID.fromString(pending.getString("operation-id", "")));
                if (!operation.serverId().isBlank() && !operation.room().isBlank()
                        && operation.revision() > 0) {
                    dispatchPendingModerationOperation(operation);
                }
            } catch (IllegalArgumentException exception) {
                plugin.getLogger().warning("Ignoring an invalid pending voice moderation operation in state.yml.");
            }
        }
    }

    /** Keep an uncertain operation in the outbox and retry it with the same revision and idempotency key. */
    public void retryModerationOperation(ModerationOperation operation, Throwable error) {
        if (error != null) {
            plugin.getLogger().log(Level.WARNING,
                    "Voice moderation was not confirmed for " + operation.playerId()
                            + "; the durable operation will be retried.", error);
        }
        scheduleModerationRetry(operation, error);
    }

    private void dispatchPendingModerationOperation(ModerationOperation operation) {
        if (!isPendingModerationOperationCurrent(operation)) return;
        VoiceModerationProvider provider = moderationProvider;
        if (provider == null) return;
        final java.util.concurrent.CompletableFuture<Void> request;
        try {
            request = provider.setMuted(operation.playerId(), operation.serverId(), operation.room(),
                    operation.muted(), operation.revision(), operation.operationId());
        } catch (RuntimeException exception) {
            scheduleModerationRetry(operation, exception);
            plugin.getLogger().log(Level.WARNING,
                    "Could not dispatch pending voice moderation operation for " + operation.playerId(), exception);
            return;
        }
        if (request == null) {
            scheduleModerationRetry(operation, new IllegalStateException("Moderation provider returned no future."));
            return;
        }
        request.whenComplete((ignored, error) -> {
            if (!plugin.isEnabled()) return;
            try {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (error != null) {
                        retryModerationOperation(operation, error);
                        return;
                    }
                    try {
                        if (!completeModerationOperation(operation)) {
                            plugin.getLogger().fine("Ignoring a superseded voice moderation completion for "
                                    + operation.playerId() + ".");
                        }
                    } catch (IOException persistenceError) {
                        retryModerationOperation(operation, persistenceError);
                    }
                });
            } catch (IllegalPluginAccessException ignoredException) {
                // The durable outbox is replayed on the next startup.
            }
        });
    }

    private void restoreSection(String path, Map<String, Object> values) {
        stateConfig.set(path, null);
        if (values != null) stateConfig.createSection(path, values);
    }

    private Map<String, Object> snapshotSection(String path) {
        var section = stateConfig.getConfigurationSection(path);
        return section == null ? null : new HashMap<>(section.getValues(false));
    }

    public boolean hasPendingModerationOperation(UUID playerId, String serverId, String room) {
        String path = PENDING_MODERATION_OPERATIONS_PATH + "."
                + moderationScopeKey(playerId, serverId, room);
        return stateConfig.getConfigurationSection(path) != null;
    }

    private boolean hasPendingAccessDenial(UUID playerId, String serverId, String room) {
        AccessMarker scope = new AccessMarker(playerId, serverId, room, 0L, new UUID(0L, 0L), "recovery");
        if (recoveryBlockedAccessScopes.contains(scope.key())) return true;
        return recoveryBlockedLegacyPlayers.contains(playerId.toString());
    }

    private boolean isPendingModerationOperationCurrent(ModerationOperation operation) {
        var pending = stateConfig.getConfigurationSection(PENDING_MODERATION_OPERATIONS_PATH + "."
                + moderationScopeKey(operation.playerId(), operation.serverId(), operation.room()));
        return pending != null
                && pending.getLong("revision", -1L) == operation.revision()
                && operation.operationId().toString().equals(pending.getString("operation-id"));
    }

    private void scheduleModerationRetry(ModerationOperation operation, Throwable failure) {
        if (!VoiceBackendHttpException.isRetryable(failure)) {
            plugin.getLogger().severe("Permanent HTTP failure while applying voice moderation for "
                    + operation.playerId() + "; the durable operation remains pending and voice admission stays blocked.");
            return;
        }
        if (!isPendingModerationOperationCurrent(operation)) return;
        String operationKey = moderationScopeKey(
                operation.playerId(), operation.serverId(), operation.room());
        int attempt = moderationRetryAttempts.merge(operationKey, 1, Integer::sum);
        if (attempt > 8) {
            plugin.getLogger().severe("Voice moderation retry limit reached for " + operation.playerId()
                    + "; the durable operation remains pending and voice admission stays blocked until an operator "
                    + "resolves the backend error or issues a newer moderation operation.");
            return;
        }
        long multiplier = 1L << Math.min(attempt - 1, 6);
        long retryDelayMillis = Math.min(300_000L, FAILURE_COOLDOWN_MILLIS * multiplier);
        try {
            Bukkit.getScheduler().runTaskLater(plugin,
                    () -> dispatchPendingModerationOperation(operation),
                    (retryDelayMillis + 49L) / 50L + 2L);
        } catch (IllegalPluginAccessException ignored) {
            // The durable outbox is replayed on the next startup.
        }
    }

    /**
     * Allocates and durably stores the next mutation revision before the HTTP request is sent.
     * A skipped revision after a crash is safe; reusing a revision is not.
     */
    public long allocateModerationRevision(UUID playerId) {
        String path = "voice-chat.moderation.revisions." + playerId;
        long current = stateConfig.getLong(path, 0L);
        if (current == Long.MAX_VALUE) {
            throw new IllegalStateException("Moderation revision counter is exhausted for this player.");
        }
        long next = current + 1L;
        stateConfig.set(path, next);
        try {
            // Atomically replace state.yml so a failed write cannot truncate the last durable revision.
            saveStateAtomically();
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE,
                    "Could not persist moderation revision; refusing to dispatch the mutation.", exception);
            throw new IllegalStateException("Could not persist moderation revision.", exception);
        }
        return next;
    }

    /** Allocates and durably stores the next remote permission-state revision. */
    public long allocateAccessRevision(UUID playerId) {
        return allocateAccessRevision(playerId, 0L);
    }

    private long allocateAccessRevision(UUID playerId, long minimumExclusive) {
        String path = "voice-chat.access-control.revisions." + playerId;
        long current = Math.max(stateConfig.getLong(path, 0L), minimumExclusive);
        if (current == Long.MAX_VALUE) {
            throw new IllegalStateException("Access-control revision counter is exhausted for this player.");
        }
        long next = current + 1L;
        stateConfig.set(path, next);
        try {
            saveStateAtomically();
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE,
                    "Could not persist access-control revision; refusing the permission update.", exception);
            throw new IllegalStateException("Could not persist access-control revision.", exception);
        }
        return next;
    }

    /** Persist the local mirror only after the trusted backend confirms enforcement. */
    public void setForceMuted(UUID playerId, boolean muted) throws IOException {
        Set<UUID> updated = new HashSet<>(forceMuted);
        boolean changed = muted ? updated.add(playerId) : updated.remove(playerId);
        if (!changed) return;

        String path = scopedMutedPlayersPath();
        List<String> serialized = updated.stream().map(UUID::toString).sorted().toList();
        stateConfig.set(path, serialized);
        try {
            saveStateAtomically();
        } catch (IOException exception) {
            // Restore the in-memory configuration to the last known durable state.
            stateConfig.set(path, forceMuted.stream().map(UUID::toString).sorted().toList());
            throw exception;
        }

        forceMuted.clear();
        forceMuted.addAll(updated);
        lastNearbyPayloads.clear();
    }

    private void saveStateAtomically() throws IOException {
        Path directory = plugin.getDataFolder().toPath();
        Files.createDirectories(directory);
        Path target = directory.resolve("state.yml");
        Path temporary = Files.createTempFile(directory, "state-", ".yml.tmp");
        try {
            stateConfig.save(temporary.toFile());
            try (FileChannel file = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                file.force(true);
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                // Revision and revocation state must never fall back to a non-atomic replacement:
                // a crash during that move could lose the last accepted revision.
                throw new IOException("The data directory does not support atomic state replacement.", exception);
            }
            // The file is already committed after the move. Directory fsync is best-effort because
            // Windows and some filesystems reject opening directories as FileChannels; reporting
            // failure here would roll back memory while leaving the new file on disk.
            try (FileChannel directoryChannel = FileChannel.open(directory, StandardOpenOption.READ)) {
                directoryChannel.force(true);
            } catch (IOException | UnsupportedOperationException exception) {
                plugin.getLogger().log(Level.WARNING,
                        "Could not sync the plugin data directory after an atomic state replacement; "
                                + "the file was replaced, but crash durability of the directory entry is reduced.",
                        exception);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** Returns the persisted mute-mirror path for the currently configured server/room scope. */
    String scopedMutedPlayersPath() {
        return scopedMutedPlayersPath(plugin.getServerId(), plugin.getRoomName());
    }

    private String scopedMutedPlayersPath(String serverId, String room) {
        String scope = serverId.length() + ":" + serverId + room;
        String encoded = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(scope.getBytes(StandardCharsets.UTF_8));
        return "voice-chat.moderation.scopes." + encoded + ".muted-players";
    }

    private boolean isCurrentModerationScope(String serverId, String room) {
        return serverId.equals(plugin.getServerId()) && room.equals(plugin.getRoomName());
    }

    /**
     * Moves dynamic recovery/revision/mute data out of config.yml so runtime writes never
     * overwrite administrator edits to endpoint, room, or proximity settings.
     */
    private void migrateLegacyState() {
        String legacyMutePath = "voice-chat.moderation.muted-players";
        String scopedMutePath = scopedMutedPlayersPath();
        List<String> revisionPaths = List.of(
                "voice-chat.access-control.revisions",
                "voice-chat.moderation.revisions");
        boolean migrated = migrateLegacyModerationOperations();
        if (!stateConfig.contains(scopedMutePath) && stateConfig.contains(legacyMutePath)) {
            stateConfig.set(scopedMutePath, stateConfig.get(legacyMutePath));
            migrated = true;
        }
        if (!stateConfig.contains(scopedMutePath) && plugin.getConfig().contains(legacyMutePath)) {
            stateConfig.set(scopedMutePath, plugin.getConfig().get(legacyMutePath));
            migrated = true;
        }
        if (stateConfig.contains(legacyMutePath)) {
            stateConfig.set(legacyMutePath, null);
            migrated = true;
        }
        for (String path : revisionPaths) {
            if (!stateConfig.contains(path) && plugin.getConfig().contains(path)) {
                stateConfig.set(path, plugin.getConfig().get(path));
                migrated = true;
            }
        }

        // UUID-only access markers cannot reveal their original server/room. Preserve them separately;
        // reconciliation performs a best-effort denial in the current scope but never discards the ambiguity.
        migrated |= migrateLegacyAccessIds(LEGACY_REMOTE_ALLOWED_SOURCE_PATH, LEGACY_REMOTE_ALLOWED_PLAYERS_PATH);
        migrated |= migrateLegacyAccessIds(LEGACY_PENDING_DENIALS_SOURCE_PATH, LEGACY_PENDING_DENIALS_PATH);
        if (stateConfig.contains(LEGACY_REMOTE_ALLOWED_SOURCE_PATH) || stateConfig.contains(LEGACY_PENDING_DENIALS_SOURCE_PATH)) {
            stateConfig.set(LEGACY_REMOTE_ALLOWED_SOURCE_PATH, null);
            stateConfig.set(LEGACY_PENDING_DENIALS_SOURCE_PATH, null);
            migrated = true;
        }
        if (!migrated) return;
        try {
            saveStateAtomically();
        } catch (IOException exception) {
            throw new IllegalStateException("Could not migrate durable voice state to state.yml.", exception);
        }
        for (String path : revisionPaths) plugin.getConfig().set(path, null);
        plugin.getConfig().set(legacyMutePath, null);
        plugin.getConfig().set(LEGACY_REMOTE_ALLOWED_SOURCE_PATH, null);
        plugin.getConfig().set(LEGACY_PENDING_DENIALS_SOURCE_PATH, null);
        try {
            plugin.saveConfig();
        } catch (RuntimeException exception) {
            plugin.getLogger().log(Level.WARNING,
                    "Voice state was migrated to state.yml, but legacy keys could not be removed from config.yml.",
                    exception);
        }
    }

    private boolean migrateLegacyModerationOperations() {
        var operations = stateConfig.getConfigurationSection(PENDING_MODERATION_OPERATIONS_PATH);
        if (operations == null) return false;
        boolean migrated = false;
        for (String legacyKey : new ArrayList<>(operations.getKeys(false))) {
            if (legacyKey.contains("|")) continue;
            final UUID playerId;
            try {
                playerId = UUID.fromString(legacyKey);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            var pending = operations.getConfigurationSection(legacyKey);
            if (pending == null) continue;
            String serverId = pending.getString("server-id", "");
            String room = pending.getString("room", "");
            if (serverId.isBlank() || room.isBlank()) {
                plugin.getLogger().warning("Preserving an invalid legacy pending moderation operation in state.yml.");
                continue;
            }
            String scopedKey = moderationScopeKey(playerId, serverId, room);
            String scopedPath = PENDING_MODERATION_OPERATIONS_PATH + "." + scopedKey;
            if (!stateConfig.contains(scopedPath)) {
                Map<String, Object> values = new HashMap<>(pending.getValues(false));
                values.put("player-id", playerId.toString());
                stateConfig.createSection(scopedPath, values);
            }
            stateConfig.set(PENDING_MODERATION_OPERATIONS_PATH + "." + legacyKey, null);
            migrated = true;
        }
        return migrated;
    }

    private boolean migrateLegacyAccessIds(String oldPath, String legacyPath) {
        List<String> oldValues = new ArrayList<>(stateConfig.getStringList(oldPath));
        if (plugin.getConfig().contains(oldPath)) oldValues.addAll(plugin.getConfig().getStringList(oldPath));
        if (oldValues.isEmpty()) return false;
        Set<String> merged = new LinkedHashSet<>(stateConfig.getStringList(legacyPath));
        merged.addAll(oldValues);
        stateConfig.set(legacyPath, merged.stream().sorted().toList());
        return true;
    }

    private Map<String, AccessMarker> readAccessMarkers(String path) {
        Map<String, AccessMarker> markers = new HashMap<>();
        Object raw = stateConfig.get(path);
        if (raw == null) return markers;
        if (!(raw instanceof List<?> values)) throw new IllegalStateException(
                "Corrupt voice access recovery state at " + path + "; refusing to discard a possible remote grant.");
        for (Object value : values) {
            if (!(value instanceof String serialized)) throw new IllegalStateException(
                    "Corrupt voice access recovery marker at " + path + "; refusing to discard a possible remote grant.");
            AccessMarker marker = AccessMarker.parse(serialized);
            markers.put(marker.key(), marker);
        }
        return markers;
    }

    private void persistRemoteAccessMarkers(AccessMarker marker, boolean allowed, boolean acknowledged)
            throws IOException {
        List<String> previousAllowed = new ArrayList<>(stateConfig.getStringList(REMOTE_ALLOWED_SCOPES_PATH));
        List<String> previousDenials = new ArrayList<>(stateConfig.getStringList(PENDING_DENIAL_SCOPES_PATH));
        Map<String, AccessMarker> allowedMarkers = readAccessMarkers(REMOTE_ALLOWED_SCOPES_PATH);
        Map<String, AccessMarker> pendingDenials = readAccessMarkers(PENDING_DENIAL_SCOPES_PATH);
        String key = marker.key();

        AccessMarker previousAllowedMarker = allowedMarkers.get(key);
        AccessMarker previousDenialMarker = pendingDenials.get(key);
        if (allowed) {
            if (previousAllowedMarker == null || marker.revision() >= previousAllowedMarker.revision()) {
                allowedMarkers.put(key, marker);
            }
            if (acknowledged && (previousDenialMarker == null
                    || previousDenialMarker.revision() <= marker.revision())) {
                pendingDenials.remove(key);
            }
        } else if (acknowledged) {
            if (previousAllowedMarker != null && previousAllowedMarker.revision() <= marker.revision()) {
                allowedMarkers.remove(key);
            }
            boolean newerGrantMayBeInFlight = previousAllowedMarker != null
                    && previousAllowedMarker.revision() > marker.revision();
            if (!newerGrantMayBeInFlight && previousDenialMarker != null
                    && previousDenialMarker.revision() <= marker.revision()) {
                pendingDenials.remove(key);
            }
        } else if (previousDenialMarker == null || marker.revision() >= previousDenialMarker.revision()) {
            pendingDenials.put(key, marker);
        }

        stateConfig.set(REMOTE_ALLOWED_SCOPES_PATH,
                allowedMarkers.values().stream().map(AccessMarker::serialize).sorted().toList());
        stateConfig.set(PENDING_DENIAL_SCOPES_PATH,
                pendingDenials.values().stream().map(AccessMarker::serialize).sorted().toList());
        try {
            saveStateAtomically();
        } catch (IOException exception) {
            stateConfig.set(REMOTE_ALLOWED_SCOPES_PATH, previousAllowed);
            stateConfig.set(PENDING_DENIAL_SCOPES_PATH, previousDenials);
            throw exception;
        }
    }

    private AccessMarker findPendingDenial(AccessMarker marker) {
        return readAccessMarkers(PENDING_DENIAL_SCOPES_PATH).get(marker.key());
    }

    private void dispatchRecoveredDenial(AccessMarker candidate, boolean finalizeOnSuccess, boolean retryExisting) {
        if (accessProvider == null) return;
        AccessMarker marker;
        if (retryExisting) {
            marker = findPendingDenial(candidate);
            if (marker == null || marker.revision() != candidate.revision()
                    || !marker.operationId().equals(candidate.operationId())) {
                // A newer denial or a confirmed grant superseded this scheduled retry.
                return;
            }
            AccessMarker newerGrant = readAccessMarkers(REMOTE_ALLOWED_SCOPES_PATH).get(candidate.key());
            if (newerGrant != null && newerGrant.revision() > candidate.revision()) {
                // Let the newer grant finish; its failure path re-arms the durable denial if needed.
                return;
            }
        } else {
            AccessMarker newerGrant = readAccessMarkers(REMOTE_ALLOWED_SCOPES_PATH).get(candidate.key());
            if (candidate.revision() > 0 && newerGrant != null
                    && newerGrant.revision() > candidate.revision()) {
                // A newer grant superseded this delayed recovery candidate; never allocate
                // a denial revision above it and revoke the newer session.
                return;
            }
            try {
                long revision = allocateAccessRevision(candidate.playerId(), candidate.revision());
                marker = new AccessMarker(candidate.playerId(), candidate.serverId(), candidate.room(),
                        revision, UUID.randomUUID(), finalizeOnSuccess ? "startup-recovery" : "shutdown-recovery");
                persistRemoteAccessMarkers(marker, false, false);
            } catch (RuntimeException | IOException exception) {
                plugin.getLogger().log(Level.WARNING,
                        "Could not persist scoped voice access denial for " + candidate.playerId()
                                + " in server " + candidate.serverId() + " / room " + candidate.room() + ".",
                        exception);
                if (plugin.isEnabled()) scheduleRecoveredDenialRetry(candidate, finalizeOnSuccess, false);
                return;
            }
        }
        final AccessMarker durableMarker = marker;
        final java.util.concurrent.CompletableFuture<Void> request;
        try {
            request = accessProvider.setPermissionAllowed(durableMarker.playerId(), durableMarker.serverId(),
                    durableMarker.room(), false, durableMarker.revision(), durableMarker.operationId(), durableMarker.reason());
        } catch (RuntimeException exception) {
            handleRecoveredDenialResult(durableMarker, finalizeOnSuccess, exception);
            return;
        }
        if (request == null) {
            handleRecoveredDenialResult(durableMarker, finalizeOnSuccess,
                    new IllegalStateException("Access-control provider returned no future."));
            return;
        }
        request.whenComplete((ignored, error) ->
                handleRecoveredDenialResult(durableMarker, finalizeOnSuccess, error));
    }

    private void handleRecoveredDenialResult(AccessMarker marker, boolean finalizeOnSuccess, Throwable error) {
        if (!plugin.isEnabled()) {
            if (error != null) {
                plugin.getLogger().log(Level.WARNING,
                        "Scoped voice access denial remains queued for " + marker.playerId() + ".", error);
            }
            return;
        }
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (error != null) {
                    plugin.getLogger().log(Level.WARNING,
                            "Scoped voice access denial remains queued for " + marker.playerId() + ".", error);
                    if (VoiceBackendHttpException.isRetryable(error)) {
                        scheduleRecoveredDenialRetry(marker, finalizeOnSuccess, true);
                    } else {
                        plugin.getLogger().severe("Permanent HTTP failure while replaying voice access denial for "
                                + marker.playerId() + "; the durable denial remains pending and admission stays blocked.");
                    }
                    return;
                }
                if (!finalizeOnSuccess) return;
                try {
                    persistRemoteAccessMarkers(marker, false, true);
                    if (findPendingDenial(marker) == null
                            && !readAccessMarkers(REMOTE_ALLOWED_SCOPES_PATH).containsKey(marker.key())) {
                        recoveryBlockedAccessScopes.remove(marker.key());
                    }
                    recoveredAccessRetryAttempts.remove(marker.key());
                } catch (IOException exception) {
                    plugin.getLogger().log(Level.SEVERE,
                            "Could not persist scoped voice access denial acknowledgement for "
                                    + marker.playerId() + ".", exception);
                    scheduleRecoveredDenialRetry(marker, true, true);
                }
            });
        } catch (IllegalPluginAccessException ignored) {
            // The durable marker remains available for the next startup.
        }
    }

    private void scheduleRecoveredDenialRetry(AccessMarker marker, boolean finalizeOnSuccess,
                                              boolean retryExisting) {
        int attempt = recoveredAccessRetryAttempts.merge(marker.key(), 1, Integer::sum);
        if (attempt > 8) {
            plugin.getLogger().severe("Remote voice denial retry limit reached for " + marker.playerId()
                    + "; the durable denial remains pending and new voice admission stays blocked until "
                    + "the backend error is resolved.");
            return;
        }
        long multiplier = 1L << Math.min(attempt - 1, 6);
        long retryDelayMillis = Math.min(300_000L, FAILURE_COOLDOWN_MILLIS * multiplier);
        try {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (plugin.isEnabled()) dispatchRecoveredDenial(marker, finalizeOnSuccess, retryExisting);
            }, (retryDelayMillis + 49L) / 50L + 2L);
        } catch (IllegalPluginAccessException ignored) {
            // The durable denial is replayed on the next startup.
        }
    }

    /** Reconcile every possible grant in its original server/room before provisioning new sessions. */
    public void reconcilePendingAccessDenials() {
        if (accessProvider == null) return;
        Map<String, AccessMarker> markers = readAccessMarkers(REMOTE_ALLOWED_SCOPES_PATH);
        recoveryBlockedAccessScopes.addAll(markers.keySet());
        for (AccessMarker pending : readAccessMarkers(PENDING_DENIAL_SCOPES_PATH).values()) {
            recoveryBlockedAccessScopes.add(pending.key());
            AccessMarker existing = markers.get(pending.key());
            if (existing == null || pending.revision() >= existing.revision()) {
                markers.put(pending.key(), pending);
            }
        }
        for (AccessMarker marker : markers.values()) dispatchRecoveredDenial(marker, true, false);

        // Old UUID-only markers are fundamentally ambiguous. Best-effort deny the configured scope,
        // but retain the legacy IDs and warn so operators know an old scope may require manual cleanup.
        Set<String> legacyIds = new LinkedHashSet<>(stateConfig.getStringList(LEGACY_REMOTE_ALLOWED_PLAYERS_PATH));
        legacyIds.addAll(stateConfig.getStringList(LEGACY_PENDING_DENIALS_PATH));
        recoveryBlockedLegacyPlayers.addAll(legacyIds);
        for (String value : legacyIds) {
            try {
                UUID playerId = UUID.fromString(value);
                plugin.getLogger().warning("Legacy voice access marker for " + playerId
                        + " has no server/room scope; attempting a denial in the current scope while retaining "
                        + "the marker for manual review.");
                dispatchRecoveredDenial(new AccessMarker(playerId, plugin.getServerId(), plugin.getRoomName(),
                        0L, new UUID(0L, 0L), "legacy-recovery"), true, false);
            } catch (IllegalArgumentException exception) {
                plugin.getLogger().warning("Ignoring an invalid UUID in legacy voice access recovery state.");
            }
        }
    }

    private void queueShutdownDenials() {
        if (accessProvider == null) return;
        Map<String, AccessMarker> markers = readAccessMarkers(REMOTE_ALLOWED_SCOPES_PATH);
        for (AccessMarker pending : readAccessMarkers(PENDING_DENIAL_SCOPES_PATH).values()) {
            AccessMarker existing = markers.get(pending.key());
            if (existing == null || pending.revision() >= existing.revision()) {
                markers.put(pending.key(), pending);
            }
        }
        for (UUID playerId : activePlayers.keySet()) {
            AccessMarker current = new AccessMarker(playerId, plugin.getServerId(), plugin.getRoomName(),
                    0L, new UUID(0L, 0L), "shutdown-recovery");
            markers.put(current.key(), current);
        }
        for (Map.Entry<UUID, Boolean> entry : pendingPermissionStates.entrySet()) {
            if (Boolean.TRUE.equals(entry.getValue())) {
                AccessMarker current = new AccessMarker(entry.getKey(), plugin.getServerId(), plugin.getRoomName(),
                        0L, new UUID(0L, 0L), "shutdown-recovery");
                markers.put(current.key(), current);
            }
        }
        for (AccessMarker marker : markers.values()) dispatchRecoveredDenial(marker, false, false);
    }

    public void shutdown() {
        queueShutdownDenials();
        activePlayers.clear();
        pendingRequests.clear();
        failedRequestCooldowns.clear();
        requestCooldowns.clear();
        malformedLogTimes.clear();
        lastNearbyPayloads.clear();
        remotePermissionStates.clear();
        pendingPermissionStates.clear();
        latestPermissionRevisions.clear();
        permissionRetryAfter.clear();
        permissionRetryAttempts.clear();
        recoveredAccessRetryAttempts.clear();
        moderationRetryAttempts.clear();
        forceMuted.clear();
    }

    private boolean send(Player player, String action, JsonObject payload) {
        try {
            return sendEncoded(player, VoiceMessageCodec.encode(action, payload));
        } catch (IOException exception) {
            plugin.getLogger().log(Level.WARNING, "Could not encode voice action " + action, exception);
            return false;
        }
    }

    private boolean sendEncoded(Player player, byte[] encoded) {
        if (!player.isOnline() || !player.getListeningPluginChannels().contains(VoiceMessageCodec.CHANNEL)) return false;
        try {
            player.sendPluginMessage(plugin, VoiceMessageCodec.CHANNEL, encoded);
            return true;
        } catch (IllegalArgumentException | IllegalStateException exception) {
            plugin.getLogger().warning("Could not deliver voice protocol message to " + player.getUniqueId() + ".");
            return false;
        }
    }
}

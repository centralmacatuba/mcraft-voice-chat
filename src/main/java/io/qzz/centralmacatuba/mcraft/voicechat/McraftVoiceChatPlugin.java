package io.qzz.centralmacatuba.mcraft.voicechat;

import io.qzz.centralmacatuba.mcraft.voicechat.command.VoiceChatCommand;
import io.qzz.centralmacatuba.mcraft.voicechat.protocol.VoiceMessageCodec;
import io.qzz.centralmacatuba.mcraft.voicechat.service.HttpVoiceAccessProvider;
import io.qzz.centralmacatuba.mcraft.voicechat.service.HttpVoiceModerationProvider;
import io.qzz.centralmacatuba.mcraft.voicechat.service.HttpVoiceTokenProvider;
import io.qzz.centralmacatuba.mcraft.voicechat.service.VoiceAccessProvider;
import io.qzz.centralmacatuba.mcraft.voicechat.service.VoiceModerationProvider;
import io.qzz.centralmacatuba.mcraft.voicechat.service.VoicePlayerManager;
import io.qzz.centralmacatuba.mcraft.voicechat.service.VoiceProximityService;
import io.qzz.centralmacatuba.mcraft.voicechat.service.VoiceTokenProvider;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import java.net.URI;
import java.time.Duration;

public class McraftVoiceChatPlugin extends JavaPlugin {
    private VoicePlayerManager playerManager;
    private VoiceProximityService proximityService;
    private VoiceTokenProvider tokenProvider;
    private VoiceModerationProvider moderationProvider;
    private VoiceAccessProvider accessProvider;
    private VoiceChatCommand voiceCommand;
    private boolean voiceChatEnabled;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        voiceChatEnabled = getConfig().getBoolean("voice-chat.enabled", true);

        // Keep the diagnostic command available even when voice chat is intentionally disabled
        // or the token backend has not been configured yet.
        voiceCommand = new VoiceChatCommand(this, null);
        PluginCommand command = getCommand("mcraftvoice");
        if (command != null) {
            command.setExecutor(voiceCommand);
            command.setTabCompleter(voiceCommand);
        } else {
            getLogger().severe("Command mcraftvoice is missing from plugin.yml.");
        }

        String endpoint = configuredString("voice-chat.token-provider.endpoint", "");
        String tokenEnvironmentVariable = configuredString(
                "voice-chat.token-provider.bearer-token-env", "MCRAFT_VOICE_BACKEND_TOKEN");
        String backendToken = System.getenv(tokenEnvironmentVariable);
        int timeoutSeconds = boundedInt("voice-chat.token-provider.request-timeout-seconds", 10, 1, 60);
        // Renamed from max-token-lifetime-seconds: the value is a JWT lifetime in
        // seconds, not a credential. The deprecated key remains a fallback.
        // ignoreDefault: the bundled default must not shadow an operator's
        // deprecated-key value in an existing config.yml.
        long maxTokenLifetimeSeconds = getConfig().contains(
                "voice-chat.token-provider.max-lifetime-seconds", true)
                ? boundedLong("voice-chat.token-provider.max-lifetime-seconds", 600, 60, 600)
                : boundedLong("voice-chat.token-provider.max-token-lifetime-seconds", 600, 60, 600);

        // Initialize remote access recovery before checking whether token provisioning is usable.
        // A broken/disabled voice-token service must not prevent persisted remote grants from being revoked.
        String accessEndpoint = configuredString("voice-chat.access-control.endpoint", "");
        if (!accessEndpoint.isBlank()) {
            try {
                URI accessUri = URI.create(accessEndpoint);
                if (backendToken == null || backendToken.isBlank()) {
                    throw new IllegalArgumentException("The access-control bearer token is unavailable.");
                }
                accessProvider = new HttpVoiceAccessProvider(
                        accessUri, backendToken, Duration.ofSeconds(timeoutSeconds));
            } catch (IllegalArgumentException exception) {
                getLogger().severe("Invalid or incomplete remote voice access-control configuration; "
                        + "verify the HTTPS endpoint and " + tokenEnvironmentVariable + ".");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        } else {
            getLogger().warning("Remote voice participant revocation is unavailable until voice-chat.access-control.endpoint is configured.");
        }

        String moderationEndpoint = configuredString("voice-chat.moderation.endpoint", "");
        if (!moderationEndpoint.isBlank() && backendToken != null && !backendToken.isBlank()) {
            try {
                moderationProvider = new HttpVoiceModerationProvider(
                        URI.create(moderationEndpoint), backendToken, Duration.ofSeconds(timeoutSeconds));
            } catch (IllegalArgumentException exception) {
                getLogger().severe("Server-side voice moderation is unavailable; verify the HTTPS endpoint and timeout settings.");
            }
        } else if (!moderationEndpoint.isBlank()) {
            getLogger().warning("Pending moderation operations cannot be reconciled until "
                    + tokenEnvironmentVariable + " is configured.");
        } else if (isModerated()) {
            getLogger().warning("Moderation commands are disabled until voice-chat.moderation.endpoint is configured.");
        }

        if (accessProvider != null || moderationProvider != null) {
            try {
                playerManager = new VoicePlayerManager(this, null, accessProvider);
            } catch (IllegalStateException exception) {
                getLogger().log(java.util.logging.Level.SEVERE,
                        "Could not load durable voice state; refusing to start without its recovery data.", exception);
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
            if (moderationProvider != null) {
                playerManager.setModerationProvider(moderationProvider);
                playerManager.reconcilePendingModerationOperations();
            }
            if (accessProvider != null) playerManager.reconcilePendingAccessDenials();
            voiceCommand.setPlayerManager(playerManager);
        }

        if (!voiceChatEnabled) {
            getLogger().info("Voice chat is disabled by configuration; /mcraftvoice status remains available.");
            return;
        }
        if (endpoint.isBlank() || backendToken == null || backendToken.isBlank()) {
            getLogger().warning("Voice chat is unavailable: configure token-provider.endpoint and the "
                    + tokenEnvironmentVariable + " environment variable.");
            return;
        }
        try {
            boolean allowInsecureLoopback = getConfig().getBoolean(
                    "voice-chat.token-provider.allow-insecure-loopback", false);
            tokenProvider = new HttpVoiceTokenProvider(URI.create(endpoint), backendToken,
                    Duration.ofSeconds(timeoutSeconds), Duration.ofSeconds(maxTokenLifetimeSeconds),
                    allowInsecureLoopback);
            if (allowInsecureLoopback) {
                getLogger().warning("Insecure loopback LiveKit WebSocket URLs are enabled for local testing only.");
            }
        } catch (IllegalArgumentException exception) {
            // Keep the manager and its scheduled recovery alive; only token provisioning is unavailable.
            getLogger().severe("Invalid voice token-provider configuration; verify the HTTPS endpoint and timeout settings.");
            return;
        }

        if (playerManager == null) {
            try {
                playerManager = new VoicePlayerManager(this, tokenProvider, accessProvider);
            } catch (IllegalStateException exception) {
                getLogger().log(java.util.logging.Level.SEVERE,
                        "Could not load durable voice state; refusing to start without its recovery data.", exception);
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
            voiceCommand.setPlayerManager(playerManager);
        } else {
            playerManager.setTokenProvider(tokenProvider);
        }
        proximityService = new VoiceProximityService(this, playerManager);
        getServer().getMessenger().registerIncomingPluginChannel(this, VoiceMessageCodec.CHANNEL, playerManager);
        getServer().getMessenger().registerOutgoingPluginChannel(this, VoiceMessageCodec.CHANNEL);
        getServer().getPluginManager().registerEvents(playerManager, this);
        // Players may already be online when this plugin is enabled/reloaded.
        for (org.bukkit.entity.Player onlinePlayer : Bukkit.getOnlinePlayers()) {
            playerManager.announceAvailable(onlinePlayer);
        }

        // Keep the scheduler interval within 1 tick (50 ms) and 1200 ticks (60 s).
        long interval = Math.max(1, Math.min(1_200,
                getConfig().getLong("voice-chat.proximity.update-interval-ticks", 10)));
        Bukkit.getScheduler().runTaskTimer(this, proximityService::tick, interval, interval);

        // Permission loss must be detected independently of the proximity update interval.
        long permissionInterval = boundedInt(
                "voice-chat.access-control.permission-check-interval-ticks", 20, 1, 200);
        Bukkit.getScheduler().runTaskTimer(this, playerManager::enforceCurrentPermissions,
                permissionInterval, permissionInterval);
        getLogger().info("Mcraft Voice Chat enabled on Paper; protocol channel: " + VoiceMessageCodec.CHANNEL);
    }

    @Override
    public void onDisable() {
        if (playerManager != null) playerManager.shutdown();
        closeHttpProvider(tokenProvider, "token");
        closeHttpProvider(accessProvider, "access-control");
        closeHttpProvider(moderationProvider, "moderation");
        HttpVoiceTokenProvider.shutdownPendingRequests();
        getServer().getMessenger().unregisterIncomingPluginChannel(this);
        getServer().getMessenger().unregisterOutgoingPluginChannel(this);
    }

    private void closeHttpProvider(Object provider, String name) {
        if (provider instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception exception) {
                getLogger().log(java.util.logging.Level.WARNING,
                        "Could not close the voice " + name + " HTTP client.", exception);
            }
        }
    }

    private String configuredString(String path, String fallback) {
        String value = getConfig().getString(path, fallback);
        return value == null ? fallback : value.trim();
    }

    private int boundedInt(String path, int fallback, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, getConfig().getInt(path, fallback)));
    }

    private long boundedLong(String path, long fallback, long minimum, long maximum) {
        return Math.max(minimum, Math.min(maximum, getConfig().getLong(path, fallback)));
    }

    public String getRoomName() {
        String room = configuredString("voice-chat.session.room", "minecraft-survival");
        return room.isBlank() ? "minecraft-survival" : room;
    }

    public String getServerId() {
        String serverId = configuredString("voice-chat.session.server-id", "mcraft");
        return serverId.isBlank() ? "mcraft" : serverId;
    }

    public double getHearingRange() {
        double configured = getConfig().getDouble("voice-chat.session.hearing-range", 32.0);
        return Double.isFinite(configured) ? Math.min(512.0, Math.max(0.0, configured)) : 32.0;
    }

    public boolean isModerated() {
        return getConfig().getBoolean("voice-chat.session.moderated", true);
    }

    public boolean isVoiceChatEnabled() {
        return voiceChatEnabled;
    }

    /** True when the local plugin configuration and token provider are initialized; this does not probe backend health. */
    public boolean isVoiceChatConfigured() {
        return voiceChatEnabled && tokenProvider != null && playerManager != null;
    }

    /** @deprecated Use {@link #isVoiceChatConfigured()}; backend reachability is checked when a session is requested. */
    @Deprecated
    public boolean isVoiceChatOperational() {
        return isVoiceChatConfigured();
    }

    public int getActiveVoiceSessionCount() {
        return playerManager == null ? 0 : playerManager.getActivePlayers().size();
    }

    public VoiceModerationProvider getModerationProvider() {
        return moderationProvider;
    }

    public boolean isServerModerationAvailable() {
        return moderationProvider != null;
    }

    public boolean isServerAccessControlAvailable() {
        return accessProvider != null;
    }
}

package io.qzz.centralmacatuba.mcraft.voicechat.service;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public interface VoiceTokenProvider extends AutoCloseable {
    @Override
    default void close() { }
    CompletableFuture<VoiceCredentials> createSession(UUID playerUuid, String username,
                                                        String serverId, String room, boolean forceMuted);
}

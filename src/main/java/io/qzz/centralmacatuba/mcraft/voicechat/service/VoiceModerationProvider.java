package io.qzz.centralmacatuba.mcraft.voicechat.service;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Applies an authoritative mute policy through the trusted server-side backend.
 * Revisions are monotonically increasing per server/room/player tuple.
 */
public interface VoiceModerationProvider extends AutoCloseable {
    @Override
    default void close() { }
    CompletableFuture<Void> setMuted(UUID playerUuid, String serverId, String room, boolean muted,
                                     long revision, UUID operationId);
}

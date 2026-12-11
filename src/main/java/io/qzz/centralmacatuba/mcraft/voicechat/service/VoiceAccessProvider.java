package io.qzz.centralmacatuba.mcraft.voicechat.service;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Synchronizes the Paper permission source with the trusted backend admission policy.
 * This source must not override independent moderation or administrative deny policies.
 */
public interface VoiceAccessProvider extends AutoCloseable {
    @Override
    default void close() { }
    CompletableFuture<Void> setPermissionAllowed(UUID playerUuid, String serverId, String room,
                                                 boolean allowed, long revision, UUID operationId, String reason);

    /** Backward-compatible default for callers without an event-specific reason. */
    default CompletableFuture<Void> setPermissionAllowed(UUID playerUuid, String serverId, String room,
                                                          boolean allowed, long revision, UUID operationId) {
        return setPermissionAllowed(playerUuid, serverId, room, allowed, revision, operationId, "unspecified");
    }
}

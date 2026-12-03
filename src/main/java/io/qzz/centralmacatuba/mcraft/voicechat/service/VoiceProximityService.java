package io.qzz.centralmacatuba.mcraft.voicechat.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.qzz.centralmacatuba.mcraft.voicechat.McraftVoiceChatPlugin;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public final class VoiceProximityService {
    private final McraftVoiceChatPlugin plugin;
    private final VoicePlayerManager playerManager;

    public VoiceProximityService(McraftVoiceChatPlugin plugin, VoicePlayerManager playerManager) {
        this.plugin = plugin;
        this.playerManager = playerManager;
    }

    /** Runs on the server thread and publishes only changed proximity payloads. */
    public void tick() {
        Collection<Player> activePlayers = playerManager.getActivePlayers();
        double hearingRange = plugin.getHearingRange();
        double hearingRangeSquared = hearingRange * hearingRange;

        // Sort once for deterministic payload ordering, then index players into range-sized
        // horizontal cells. Each listener only inspects its own cell and the eight neighbors.
        List<PlayerSnapshot> snapshots = new ArrayList<>();
        for (Player player : activePlayers) {
            if (!player.isOnline()) continue;
            Location location = player.getLocation();
            snapshots.add(new PlayerSnapshot(player, location));
        }
        snapshots.sort(Comparator.comparing(snapshot -> snapshot.player().getUniqueId()));

        ProximitySpatialIndex<PlayerSnapshot> index =
                new ProximitySpatialIndex<>(Math.max(1.0, hearingRange));
        for (PlayerSnapshot snapshot : snapshots) {
            index.add(snapshot, snapshot.worldId(), snapshot.location().getX(), snapshot.location().getZ());
        }

        for (PlayerSnapshot listenerSnapshot : snapshots) {
            Player listener = listenerSnapshot.player();
            JsonArray nearby = new JsonArray();
            JsonArray muted = new JsonArray();

            List<PlayerSnapshot> candidates = index.candidates(
                    listenerSnapshot.worldId(), listenerSnapshot.location().getX(),
                    listenerSnapshot.location().getZ());
            candidates.sort(Comparator
                    .comparingDouble((PlayerSnapshot candidate) ->
                            listenerSnapshot.location().distanceSquared(candidate.location()))
                    .thenComparing(candidate -> candidate.player().getUniqueId()));

            for (PlayerSnapshot speakerSnapshot : candidates) {
                Player speaker = speakerSnapshot.player();
                if (speaker.getUniqueId().equals(listener.getUniqueId()) || !speaker.isOnline()) continue;
                if (listenerSnapshot.location().distanceSquared(speakerSnapshot.location()) > hearingRangeSquared) {
                    continue;
                }

                UUID speakerId = speaker.getUniqueId();
                JsonObject entry = new JsonObject();
                entry.addProperty("identity", speakerId.toString());
                entry.addProperty("username", speaker.getName());
                nearby.add(entry);
                if (playerManager.isForceMuted(speakerId)) muted.add(speakerId.toString());
                // Candidates are already sorted by distance and UUID. Stop after the same
                // eligible-player cap enforced by sendNearby to avoid building discarded JSON.
                if (nearby.size() >= VoicePlayerManager.MAX_NEARBY_PLAYERS) break;
            }
            playerManager.sendNearby(listener, nearby, muted);
        }
    }

    private record PlayerSnapshot(Player player, Location location) {
        private UUID worldId() {
            return location.getWorld().getUID();
        }
    }
}

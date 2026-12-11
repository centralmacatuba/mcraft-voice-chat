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
import java.util.PriorityQueue;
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

            Comparator<NearbyCandidate> nearestFirst = Comparator
                    .comparingDouble(NearbyCandidate::distanceSquared)
                    .thenComparing(candidate -> candidate.snapshot().player().getUniqueId());
            PriorityQueue<NearbyCandidate> nearest = new PriorityQueue<>(
                    VoicePlayerManager.MAX_NEARBY_PLAYERS, nearestFirst.reversed());
            for (PlayerSnapshot candidate : index.candidates(
                    listenerSnapshot.worldId(), listenerSnapshot.location().getX(),
                    listenerSnapshot.location().getZ())) {
                Player speaker = candidate.player();
                if (speaker.getUniqueId().equals(listener.getUniqueId()) || !speaker.isOnline()) continue;
                double distanceSquared = listenerSnapshot.location().distanceSquared(candidate.location());
                if (distanceSquared > hearingRangeSquared) continue;
                NearbyCandidate eligible = new NearbyCandidate(candidate, distanceSquared);
                if (nearest.size() < VoicePlayerManager.MAX_NEARBY_PLAYERS) {
                    nearest.add(eligible);
                } else if (nearestFirst.compare(eligible, nearest.peek()) < 0) {
                    nearest.poll();
                    nearest.add(eligible);
                }
            }

            List<NearbyCandidate> selected = new ArrayList<>(nearest);
            selected.sort(nearestFirst);
            for (NearbyCandidate selectedCandidate : selected) {
                Player speaker = selectedCandidate.snapshot().player();
                UUID speakerId = speaker.getUniqueId();
                JsonObject entry = new JsonObject();
                entry.addProperty("identity", speakerId.toString());
                entry.addProperty("username", speaker.getName());
                nearby.add(entry);
                if (playerManager.isForceMuted(speakerId)) muted.add(speakerId.toString());
            }
            playerManager.sendNearby(listener, nearby, muted);
        }
    }

    private record NearbyCandidate(PlayerSnapshot snapshot, double distanceSquared) { }

    private record PlayerSnapshot(Player player, Location location) {
        private UUID worldId() {
            return location.getWorld().getUID();
        }
    }
}

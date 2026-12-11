package io.qzz.centralmacatuba.mcraft.voicechat.service;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProximitySpatialIndexTest {
    @Test
    void returnsCandidatesFromNeighboringCells() {
        UUID world = UUID.randomUUID();
        ProximitySpatialIndex<String> index = new ProximitySpatialIndex<>(32.0);
        index.add("same-cell", world, 1.0, 1.0);
        index.add("neighbor-cell", world, 33.0, 1.0);
        index.add("far-cell", world, 100.0, 1.0);

        List<String> candidates = index.candidates(world, 31.0, 1.0);

        assertEquals(2, candidates.size());
        assertTrue(candidates.contains("same-cell"));
        assertTrue(candidates.contains("neighbor-cell"));
    }

    @Test
    void doesNotMixWorlds() {
        UUID world = UUID.randomUUID();
        ProximitySpatialIndex<String> index = new ProximitySpatialIndex<>(16.0);
        index.add("same-world", world, 0.0, 0.0);
        index.add("other-world", UUID.randomUUID(), 0.0, 0.0);

        assertEquals(List.of("same-world"), index.candidates(world, 0.0, 0.0));
    }

    @Test
    void handlesNegativeCoordinatesAcrossCellBoundaries() {
        UUID world = UUID.randomUUID();
        ProximitySpatialIndex<String> index = new ProximitySpatialIndex<>(10.0);
        index.add("across-origin", world, -0.1, 0.0);

        assertEquals(List.of("across-origin"), index.candidates(world, 0.1, 0.0));
    }

    @Test
    void includesFloatingPointBoundaryCandidateButLeavesExactRangeFilteringToCaller() {
        UUID world = UUID.randomUUID();
        ProximitySpatialIndex<String> index = new ProximitySpatialIndex<>(32.0);
        double listenerX = -1.0e-15;
        double inRangeX = 32.0;
        double outsideRangeX = Math.nextUp(32.0);
        index.add("boundary", world, inRangeX, 0.0);
        index.add("outside", world, outsideRangeX, 0.0);

        List<String> candidates = index.candidates(world, listenerX, 0.0);

        assertTrue(candidates.contains("boundary"),
                "The grid must include a candidate accepted by double-precision distance filtering.");
        assertTrue(candidates.contains("outside"),
                "The conservative query may include a nearby extra candidate.");
        assertTrue(Math.pow(inRangeX - listenerX, 2) <= 32.0 * 32.0);
        assertTrue(Math.pow(outsideRangeX - listenerX, 2) > 32.0 * 32.0,
                "The caller's exact distance check must still exclude candidates outside the hearing range.");
    }

    @Test
    void prunesLargeSparseWorldToNearbyGridCells() {
        UUID world = UUID.randomUUID();
        ProximitySpatialIndex<Integer> index = new ProximitySpatialIndex<>(32.0);
        int population = 10_000;

        for (int x = 0; x < 100; x++) {
            for (int z = 0; z < 100; z++) {
                index.add(x * 100 + z, world, x * 64.0, z * 64.0);
            }
        }

        List<Integer> candidates = index.candidates(world, 0.5, 0.5);

        assertEquals(1, candidates.size());
        assertEquals(0, candidates.getFirst());
        assertTrue(candidates.size() < population / 1_000,
                "A sparse query should inspect a small fraction of the world population.");
    }

    @Test
    void candidateLookupNeverOmitsPlayersWithinHorizontalHearingRange() {
        UUID world = UUID.randomUUID();
        ProximitySpatialIndex<Integer> index = new ProximitySpatialIndex<>(32.0);
        List<double[]> positions = new ArrayList<>();
        Random random = new Random(20_261_129L);

        for (int player = 0; player < 10_000; player++) {
            double x = random.nextDouble(-10_000.0, 10_000.0);
            double z = random.nextDouble(-10_000.0, 10_000.0);
            positions.add(new double[]{x, z});
            index.add(player, world, x, z);
        }

        for (int query = 0; query < 100; query++) {
            double x = random.nextDouble(-10_000.0, 10_000.0);
            double z = random.nextDouble(-10_000.0, 10_000.0);
            Set<Integer> candidates = new HashSet<>(index.candidates(world, x, z));

            for (int player = 0; player < positions.size(); player++) {
                double[] position = positions.get(player);
                double dx = position[0] - x;
                double dz = position[1] - z;
                if (dx * dx + dz * dz <= 32.0 * 32.0) {
                    assertTrue(candidates.contains(player),
                            "The spatial index omitted an in-range player at query " + query);
                }
            }
        }
    }

    @Test
    void denseClusterRetainsAllCandidatesForExactDistanceFiltering() {
        UUID world = UUID.randomUUID();
        ProximitySpatialIndex<Integer> index = new ProximitySpatialIndex<>(32.0);
        int population = 1_000;

        for (int player = 0; player < population; player++) {
            index.add(player, world, (player % 20) * 0.1, (player / 20) * 0.1);
        }

        assertEquals(population, index.candidates(world, 0.0, 0.0).size());
    }
}

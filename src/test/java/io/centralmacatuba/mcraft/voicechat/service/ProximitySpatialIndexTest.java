package io.centralmacatuba.mcraft.voicechat.service;

import org.junit.jupiter.api.Test;

import java.util.List;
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
}

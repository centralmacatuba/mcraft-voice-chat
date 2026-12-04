package io.qzz.centralmacatuba.mcraft.voicechat.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Horizontal uniform-grid index for proximity queries. Exact 3D distance checks remain
 * the caller's responsibility; this index only narrows the candidate set.
 */
final class ProximitySpatialIndex<T> {
    private final double cellSize;
    private final Map<Cell, List<T>> cells = new HashMap<>();

    ProximitySpatialIndex(double cellSize) {
        if (!Double.isFinite(cellSize) || cellSize <= 0.0) {
            throw new IllegalArgumentException("Cell size must be finite and positive.");
        }
        this.cellSize = cellSize;
    }

    void add(T value, UUID worldId, double x, double z) {
        Cell cell = cell(worldId, x, z);
        cells.computeIfAbsent(cell, ignored -> new ArrayList<>()).add(value);
    }

    List<T> candidates(UUID worldId, double x, double z) {
        // Expand the horizontal query bounds by one representable double so that
        // a point exactly on the range boundary is not lost to floating-point rounding.
        long minX = coordinate(Math.nextDown(x - cellSize));
        long maxX = coordinate(Math.nextUp(x + cellSize));
        long minZ = coordinate(Math.nextDown(z - cellSize));
        long maxZ = coordinate(Math.nextUp(z + cellSize));
        List<T> result = new ArrayList<>();
        for (long cellX = minX; cellX <= maxX; cellX++) {
            for (long cellZ = minZ; cellZ <= maxZ; cellZ++) {
                List<T> bucket = cells.get(new Cell(worldId, cellX, cellZ));
                if (bucket != null) result.addAll(bucket);
            }
        }
        return result;
    }

    private Cell cell(UUID worldId, double x, double z) {
        return new Cell(worldId, coordinate(x), coordinate(z));
    }

    private long coordinate(double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Coordinates must be finite.");
        return (long) Math.floor(value / cellSize);
    }

    private record Cell(UUID worldId, long x, long z) {}
}

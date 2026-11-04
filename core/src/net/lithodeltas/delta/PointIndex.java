package net.lithodeltas.delta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Spatial lookup of channel centerline points, so "how close is the nearest other channel?"
 * does not have to scan every point of every channel.
 */
public final class PointIndex {

    /** One indexed centerline point. */
    public record Entry(
            int channelId,
            int pointIndex,
            Vec2 point,
            double halfWidth
    ) {
    }

    private final double cellSize;
    private final Map<Long, List<Entry>> cells = new HashMap<>();

    /**
     * Create an empty index.
     *
     * Args:
     *     cellSize
     *         Bucket size in blocks. Queries are fastest when it is near the query radius.
     *
     * Returns:
     *     A new index.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public PointIndex(
            double cellSize
    ) {
        this.cellSize = cellSize;
    }

    /**
     * Add every point of a channel.
     *
     * Args:
     *     channel
     *         Channel whose points and widths are indexed.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Stores the points in this index.
     *
     * Raises:
     *     None
     */
    public void addChannel(
            Channel channel
    ) {
        for (int index = 0; index < channel.size(); index++) {
            Vec2 point = channel.points.get(index);
            double halfWidth = channel.width[index] / 2.0;
            Entry entry = new Entry(channel.id, index, point, halfWidth);

            cells.computeIfAbsent(key(point.x(), point.z()), unused -> new ArrayList<>()).add(entry);
        }
    }

    /**
     * Find all indexed points within a radius.
     *
     * Args:
     *     center
     *         Query point.
     *     radius
     *         Search radius in blocks.
     *
     * Returns:
     *     Entries whose point lies within the radius.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public List<Entry> near(
            Vec2 center,
            double radius
    ) {
        List<Entry> found = new ArrayList<>();

        long minCellX = (long) Math.floor((center.x() - radius) / cellSize);
        long maxCellX = (long) Math.floor((center.x() + radius) / cellSize);
        long minCellZ = (long) Math.floor((center.z() - radius) / cellSize);
        long maxCellZ = (long) Math.floor((center.z() + radius) / cellSize);

        for (long cellX = minCellX; cellX <= maxCellX; cellX++) {
            for (long cellZ = minCellZ; cellZ <= maxCellZ; cellZ++) {
                List<Entry> bucket = cells.get(pack(cellX, cellZ));

                if (bucket == null) {
                    continue;
                }

                for (Entry entry : bucket) {
                    if (entry.point().distance(center) <= radius) {
                        found.add(entry);
                    }
                }
            }
        }

        return found;
    }

    /**
     * Bucket key for a position.
     *
     * Args:
     *     x
     *         Block x.
     *     z
     *         Block z.
     *
     * Returns:
     *     Packed bucket key.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private long key(
            double x,
            double z
    ) {
        long cellX = (long) Math.floor(x / cellSize);
        long cellZ = (long) Math.floor(z / cellSize);

        return pack(cellX, cellZ);
    }

    /**
     * Pack two bucket coordinates into one key.
     *
     * Args:
     *     cellX
     *         Bucket x.
     *     cellZ
     *         Bucket z.
     *
     * Returns:
     *     Packed key.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static long pack(
            long cellX,
            long cellZ
    ) {
        return (cellX << 32) ^ (cellZ & 0xFFFFFFFFL);
    }
}

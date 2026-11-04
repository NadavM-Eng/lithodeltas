package net.lithodeltas.world;

import java.util.List;

import net.lithodeltas.delta.Vec2;

/**
 * A placed delta in world blocks: for every column in its box, how strongly the delta
 * replaces the real terrain, the height it asks for and what the lab put there.
 *
 * Args:
 *     minX
 *         West edge of the box (block x).
 *     minZ
 *         North edge of the box (block z).
 *     width
 *         Box size along x.
 *     depth
 *         Box size along z.
 *     weight
 *         Per column, 0 (real terrain) to 1 (delta terrain).
 *     top
 *         Per column, the y of the top solid block the delta asks for (fractional; in the
 *         fade ring already blended with the real height).
 *     kind
 *         Per column, 0 land, 1 inland water (channel or pond), 2 sea.
 *     surface
 *         Per column, the lab surface code (TerrainMap.SEA ... MARSH), or -1 in the fade ring.
 *     vegetation
 *         Per column, the lab vegetation code (TerrainMap.VEG_*).
 *     carveOnly
 *         Per column, the delta may only lower the real terrain here (never raise it).
 *     realTop
 *         Per column, the sampled real ground height (where the delta blends into it).
 *     blend
 *         Per column, how much the game uses the delta's surface (top) instead of the real
 *         terrain: 1 inside, falling to 0 only in a thin outer band where top is about the
 *         real height.
 *     valley
 *         Per column, how strongly the world's own terrain is asked to form a low valley
 *         (0..1; see ValleyField).
 *     landContinents
 *         Continents value of the river's upstream land.
 *     biomeSample
 *         The upstream point whose biome the delta land takes.
 */
public record DeltaRaster(
        int minX,
        int minZ,
        int width,
        int depth,
        float[] weight,
        float[] top,
        byte[] kind,
        byte[] surface,
        byte[] vegetation,
        boolean[] carveOnly,
        float[] realTop,
        float[] blend,
        float[] valley,
        double landContinents,
        List<Vec2> biomeSamples,
        Vec2 seaSample,
        Vec2 riverSample
) {

    /**
     * Index of a world column in the arrays, or -1 if it lies outside the box.
     *
     * Args:
     *     x
     *         Block x.
     *     z
     *         Block z.
     *
     * Returns:
     *     The index, or -1.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public int indexOf(
            int x,
            int z
    ) {
        int column = x - minX;
        int row = z - minZ;

        if (column < 0 || row < 0 || column >= width || row >= depth) {
            return -1;
        }

        return row * width + column;
    }

    /**
     * Whether the box overlaps an area.
     *
     * Args:
     *     areaMinX
     *         West edge of the area.
     *     areaMinZ
     *         North edge of the area.
     *     areaMaxX
     *         East edge of the area (exclusive).
     *     areaMaxZ
     *         South edge of the area (exclusive).
     *
     * Returns:
     *     True if they overlap.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public boolean overlaps(
            int areaMinX,
            int areaMinZ,
            int areaMaxX,
            int areaMaxZ
    ) {
        return areaMinX < minX + width && areaMaxX > minX && areaMinZ < minZ + depth && areaMaxZ > minZ;
    }

    /**
     * Whether the delta puts dry land in a column.
     *
     * Args:
     *     index
     *         Column index.
     *
     * Returns:
     *     True for land.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public boolean isLand(
            int index
    ) {
        return kind[index] == 0;
    }
}

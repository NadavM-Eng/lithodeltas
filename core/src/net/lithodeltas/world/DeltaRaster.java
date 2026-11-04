package net.lithodeltas.world;

/**
 * A placed delta in world blocks: for every column in its box, how strongly the delta
 * replaces the real terrain and the height it asks for.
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
 *         Per column, the y of the delta's top solid block.
 *     land
 *         Per column, whether the delta puts dry land there (used for the biome).
 *     landContinents
 *         Continents value of the river's upstream land, given to delta land so it gets
 *         the land biome of the river banks.
 */
public record DeltaRaster(
        int minX,
        int minZ,
        int width,
        int depth,
        float[] weight,
        short[] top,
        boolean[] land,
        double landContinents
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
}

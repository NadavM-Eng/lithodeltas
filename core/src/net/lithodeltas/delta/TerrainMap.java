package net.lithodeltas.delta;

import java.util.Arrays;

/**
 * Top-down block map of the delta area: one cell = one block column.
 *
 * Heights are relative to sea level: 0 is the water surface (Minecraft y = 63 in the lab),
 * positive is land above water, negative is the bottom of water.
 */
public final class TerrainMap {

    /** Surface material of a column. Codes are stable: the viewer relies on them. */
    public static final byte SEA = 0;
    public static final byte CHANNEL = 1;
    public static final byte POND = 2;
    public static final byte SAND = 3;
    public static final byte GRASS = 4;
    public static final byte MARSH = 5;

    /** Region of a column. */
    public static final byte REGION_MAINLAND = 0;
    public static final byte REGION_DELTA = 1;
    public static final byte REGION_BAR = 2;

    /** Vegetation on a column. */
    public static final byte VEG_NONE = 0;
    public static final byte VEG_BUSH = 1;
    public static final byte VEG_TREE = 2;
    public static final byte VEG_REED = 3;
    public static final byte VEG_FLOWER = 4;
    public static final byte VEG_LILY = 5;

    public final int minX;
    public final int minZ;
    public final int width;
    public final int depth;

    public final byte[] surface;
    public final short[] height;
    public final byte[] region;
    public final byte[] vegetation;
    public final short[] channelId;

    /**
     * Create an empty map (all sea at height 0).
     *
     * Args:
     *     minX
     *         Block x of the first column.
     *     minZ
     *         Block z of the first row.
     *     width
     *         Number of columns (x direction).
     *     depth
     *         Number of rows (z direction).
     *
     * Returns:
     *     A new map.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public TerrainMap(
            int minX,
            int minZ,
            int width,
            int depth
    ) {
        this.minX = minX;
        this.minZ = minZ;
        this.width = width;
        this.depth = depth;

        int cells = width * depth;

        this.surface = new byte[cells];
        this.height = new short[cells];
        this.region = new byte[cells];
        this.vegetation = new byte[cells];
        this.channelId = new short[cells];

        Arrays.fill(channelId, (short) -1);
    }

    /**
     * Array index of a column.
     *
     * Args:
     *     column
     *         Column number (0 .. width-1).
     *     row
     *         Row number (0 .. depth-1).
     *
     * Returns:
     *     Index into the cell arrays.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public int index(
            int column,
            int row
    ) {
        return row * width + column;
    }

    /**
     * Whether a column/row pair is inside the map.
     *
     * Args:
     *     column
     *         Column number.
     *     row
     *         Row number.
     *
     * Returns:
     *     True when inside.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public boolean inside(
            int column,
            int row
    ) {
        return column >= 0 && row >= 0 && column < width && row < depth;
    }

    /**
     * Whether a cell holds water (sea, channel or pond).
     *
     * Args:
     *     index
     *         Cell index.
     *
     * Returns:
     *     True for water surfaces.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public boolean isWater(
            int index
    ) {
        byte value = surface[index];

        return value == SEA || value == CHANNEL || value == POND;
    }

    /**
     * Block x at the center of a column.
     *
     * Args:
     *     column
     *         Column number.
     *
     * Returns:
     *     Block x coordinate.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public double worldX(
            int column
    ) {
        return minX + column + 0.5;
    }

    /**
     * Block z at the center of a row.
     *
     * Args:
     *     row
     *         Row number.
     *
     * Returns:
     *     Block z coordinate.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public double worldZ(
            int row
    ) {
        return minZ + row + 0.5;
    }
}

package net.lithodeltas.world;

import java.util.List;

import net.lithodeltas.delta.Vec2;

/**
 * A placed delta in world blocks: for every column in its box, how strongly the delta
 * replaces the real terrain, the height it asks for and what the lab put there.
 *
 * Stored packed to save memory: the box is cut into 16x16 tiles, tiles where the delta does
 * nothing (no weight, no valley) are not stored, and fractions and heights are kept as 16-bit
 * numbers (fractions to 1/65535, heights to 1/64 block). A planned delta takes a few MB
 * instead of 15-25 MB. The constructor takes the full arrays and packs them.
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
public final class DeltaRaster {

    private static final int TILE = 16;
    private static final double FRACTION = 65535.0;
    private static final double HEIGHT = 64.0;

    private final int minX;
    private final int minZ;
    private final int width;
    private final int depth;
    private final int tilesX;
    private final int[] tileStart;
    private final char[] weight;
    private final char[] blend;
    private final char[] valley;
    private final short[] top;
    private final short[] realTop;
    private final byte[] kind;
    private final byte[] surface;
    private final byte[] vegetation;
    private final double landContinents;
    private final List<Vec2> biomeSamples;
    private final Vec2 seaSample;
    private final Vec2 riverSample;

    /**
     * Pack a placed delta.
     *
     * Args:
     *     (see the class description; arrays are width x depth, row by row; carveOnly is kept
     *     as a flag in kind)
     *
     * Returns:
     *     The packed raster.
     *
     * Side effects:
     *     None (the arrays are copied).
     *
     * Raises:
     *     None
     */
    public DeltaRaster(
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
        this.minX = minX;
        this.minZ = minZ;
        this.width = width;
        this.depth = depth;
        this.landContinents = landContinents;
        this.biomeSamples = List.copyOf(biomeSamples);
        this.seaSample = seaSample;
        this.riverSample = riverSample;
        this.tilesX = (width + TILE - 1) / TILE;

        int tilesZ = (depth + TILE - 1) / TILE;
        this.tileStart = new int[tilesX * tilesZ];
        int used = 0;

        for (int tile = 0; tile < tileStart.length; tile++) {
            tileStart[tile] = tileUsed(tile, weight, valley) ? used++ * TILE * TILE : -1;
        }

        int cells = used * TILE * TILE;
        this.weight = new char[cells];
        this.blend = new char[cells];
        this.valley = new char[cells];
        this.top = new short[cells];
        this.realTop = new short[cells];
        this.kind = new byte[cells];
        this.surface = new byte[cells];
        this.vegetation = new byte[cells];

        for (int row = 0; row < depth; row++) {
            for (int column = 0; column < width; column++) {
                int full = row * width + column;
                int at = slot(full);

                if (at < 0) {
                    continue;
                }

                this.weight[at] = fraction(weight[full]);
                this.blend[at] = fraction(blend[full]);
                this.valley[at] = fraction(valley[full]);
                this.top[at] = height(top[full]);
                this.realTop[at] = height(realTop[full]);
                this.kind[at] = (byte) (kind[full] | (carveOnly[full] ? 0x40 : 0));
                this.surface[at] = surface[full];
                this.vegetation[at] = vegetation[full];
            }
        }
    }

    /**
     * Whether a tile has any weight or valley (otherwise it is not stored).
     *
     * Args:
     *     tile
     *         Tile number.
     *     weight
     *         Full weight array.
     *     valley
     *         Full valley array.
     *
     * Returns:
     *     True if the tile is needed.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private boolean tileUsed(
            int tile,
            float[] weight,
            float[] valley
    ) {
        int firstColumn = (tile % tilesX) * TILE;
        int firstRow = (tile / tilesX) * TILE;

        for (int row = firstRow; row < Math.min(depth, firstRow + TILE); row++) {
            for (int column = firstColumn; column < Math.min(width, firstColumn + TILE); column++) {
                int full = row * width + column;

                if (weight[full] > 0 || valley[full] > 0) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Where a box index is stored, or -1 for a column in an empty tile.
     *
     * Args:
     *     index
     *         Box index (row * width + column).
     *
     * Returns:
     *     The packed position, or -1.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private int slot(
            int index
    ) {
        int row = index / width;
        int column = index % width;
        int start = tileStart[(row / TILE) * tilesX + column / TILE];

        return start < 0 ? -1 : start + (row % TILE) * TILE + column % TILE;
    }

    private static char fraction(
            float value
    ) {
        return (char) Math.round(Math.max(0, Math.min(1, value)) * FRACTION);
    }

    private static short height(
            float value
    ) {
        return (short) Math.round(Math.max(-500, Math.min(500, value)) * HEIGHT);
    }

    /** West edge (block x). */
    public int minX() {
        return minX;
    }

    /** North edge (block z). */
    public int minZ() {
        return minZ;
    }

    /** Box size along x. */
    public int width() {
        return width;
    }

    /** Box size along z. */
    public int depth() {
        return depth;
    }

    /** Continents value of the river's upstream land. */
    public double landContinents() {
        return landContinents;
    }

    /** Points whose biome the delta land may take, best first. */
    public List<Vec2> biomeSamples() {
        return biomeSamples;
    }

    /** A point at sea in front of the mouth. */
    public Vec2 seaSample() {
        return seaSample;
    }

    /** A point in the river upstream of the delta. */
    public Vec2 riverSample() {
        return riverSample;
    }

    /** 0 (real terrain) to 1 (delta terrain) at a box index. */
    public float weight(
            int index
    ) {
        int at = slot(index);

        return at < 0 ? 0 : (float) (weight[at] / FRACTION);
    }

    /** How much the game uses the delta's surface at a box index. */
    public float blend(
            int index
    ) {
        int at = slot(index);

        return at < 0 ? 0 : (float) (blend[at] / FRACTION);
    }

    /** How strongly the world forms a valley at a box index. */
    public float valley(
            int index
    ) {
        int at = slot(index);

        return at < 0 ? 0 : (float) (valley[at] / FRACTION);
    }

    /** Height of the top solid block the delta asks for at a box index. */
    public float top(
            int index
    ) {
        int at = slot(index);

        return at < 0 ? 0 : (float) (top[at] / HEIGHT);
    }

    /** The sampled real ground height at a box index. */
    public float realTop(
            int index
    ) {
        int at = slot(index);

        return at < 0 ? 0 : (float) (realTop[at] / HEIGHT);
    }

    /** 0 land, 1 inland water, 2 sea at a box index. */
    public byte kind(
            int index
    ) {
        int at = slot(index);

        return at < 0 ? 0 : (byte) (kind[at] & 0x3f);
    }

    /** Whether the delta may only lower the terrain at a box index. */
    public boolean carveOnly(
            int index
    ) {
        int at = slot(index);

        return at >= 0 && (kind[at] & 0x40) != 0;
    }

    /** Lab surface code at a box index (-1 in the fade ring or outside). */
    public byte surface(
            int index
    ) {
        int at = slot(index);

        return at < 0 ? -1 : surface[at];
    }

    /** Lab vegetation code at a box index. */
    public byte vegetation(
            int index
    ) {
        int at = slot(index);

        return at < 0 ? 0 : vegetation[at];
    }

    /** Bytes this raster takes (roughly). */
    public long bytes() {
        return (long) weight.length * 13 + tileStart.length * 4L;
    }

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
        return kind(index) == 0;
    }
}

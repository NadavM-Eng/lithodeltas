package net.lithodeltas.world;

/**
 * Reads the world's terrain noise at a block column, without generating chunks.
 *
 * The mod implements this with Minecraft's RandomState (Lithosphere's rivers noise and the
 * router's continents value); the offline preview implements it the same way outside the game.
 */
public interface TerrainSampler {

    /**
     * Lithosphere's rivers noise at a column. Zero on a river's center line.
     *
     * Args:
     *     x
     *         Block x.
     *     z
     *         Block z.
     *
     * Returns:
     *     The noise value (rivers run where it is near zero).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    double river(
            double x,
            double z
    );

    /**
     * The continents value at a column. Low values are sea, high values are land.
     *
     * Args:
     *     x
     *         Block x.
     *     z
     *         Block z.
     *
     * Returns:
     *     The continents value.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    double continents(
            double x,
            double z
    );

    /**
     * Exact ground (or sea floor) height of a column: the top solid block's y.
     * Slow (it runs the full terrain shaping for one column), so it is used only at a few
     * points near each mouth.
     *
     * Args:
     *     x
     *         Block x.
     *     z
     *         Block z.
     *
     * Returns:
     *     The y of the highest solid block.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    int groundHeight(
            int x,
            int z
    );

    /**
     * Exact ground height with a delta's valley applied to the world's terrain (the delta
     * being planned asks Lithosphere for a low valley; the real heights around it are read
     * with that valley in place). Samplers without valley support ignore the field.
     *
     * Args:
     *     x
     *         Block x.
     *     z
     *         Block z.
     *     valley
     *         The valley of the delta being planned.
     *
     * Returns:
     *     The y of the highest solid block.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    default int groundHeight(
            int x,
            int z,
            ValleyField valley
    ) {
        return groundHeight(x, z);
    }
}

package net.lithodeltas.world;

/**
 * How strongly a delta asks the world's own terrain (Lithosphere) to form a low river valley
 * at a column: 0 = untouched, 1 = valley floor at about the water level.
 */
public interface ValleyField {

    /** A field that is 0 everywhere. */
    ValleyField NONE = (x, z) -> 0;

    /**
     * The valley strength at a column.
     *
     * Args:
     *     x
     *         Block x.
     *     z
     *         Block z.
     *
     * Returns:
     *     Strength in 0..1.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    double at(
            int x,
            int z
    );
}

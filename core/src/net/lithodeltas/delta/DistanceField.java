package net.lithodeltas.delta;

import java.util.Arrays;

/**
 * Fast approximate distance map on the block grid (two-pass chamfer transform).
 *
 * For every cell it gives the distance in blocks to the nearest "source" cell.
 */
public final class DistanceField {

    private static final float STRAIGHT = 1.0f;
    private static final float DIAGONAL = 1.4142f;

    /**
     * Not instantiable; use {@link #compute}.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private DistanceField() {
    }

    /**
     * Compute distances to the nearest source cell.
     *
     * Args:
     *     sources
     *         True for source cells (distance 0).
     *     width
     *         Grid width.
     *     depth
     *         Grid depth.
     *
     * Returns:
     *     Distance per cell in blocks (very large where no source exists).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public static float[] compute(
            boolean[] sources,
            int width,
            int depth
    ) {
        float[] distance = new float[width * depth];
        Arrays.fill(distance, 1e9f);

        for (int index = 0; index < distance.length; index++) {
            if (sources[index]) {
                distance[index] = 0;
            }
        }

        for (int row = 0; row < depth; row++) {
            for (int column = 0; column < width; column++) {
                int index = row * width + column;
                float best = distance[index];

                if (column > 0) {
                    best = Math.min(best, distance[index - 1] + STRAIGHT);
                }

                if (row > 0) {
                    best = Math.min(best, distance[index - width] + STRAIGHT);

                    if (column > 0) {
                        best = Math.min(best, distance[index - width - 1] + DIAGONAL);
                    }

                    if (column < width - 1) {
                        best = Math.min(best, distance[index - width + 1] + DIAGONAL);
                    }
                }

                distance[index] = best;
            }
        }

        for (int row = depth - 1; row >= 0; row--) {
            for (int column = width - 1; column >= 0; column--) {
                int index = row * width + column;
                float best = distance[index];

                if (column < width - 1) {
                    best = Math.min(best, distance[index + 1] + STRAIGHT);
                }

                if (row < depth - 1) {
                    best = Math.min(best, distance[index + width] + STRAIGHT);

                    if (column < width - 1) {
                        best = Math.min(best, distance[index + width + 1] + DIAGONAL);
                    }

                    if (column > 0) {
                        best = Math.min(best, distance[index + width - 1] + DIAGONAL);
                    }
                }

                distance[index] = best;
            }
        }

        return distance;
    }
}

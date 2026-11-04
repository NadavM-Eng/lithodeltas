package net.lithodeltas.mod;

import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;

/**
 * Remembers a 2D (height-independent) density function's last value per thread, so scanning
 * one column top to bottom computes it once instead of once per height. This is what the game
 * does for its own 2D caches inside a chunk; the mod's ground scans run outside chunks.
 *
 * Only used by the mod's own copy of the terrain functions (never placed in the world's
 * router, never saved).
 */
final class ColumnCache implements DensityFunction {

    /** Per thread: the number of the current column scan (values from older scans are stale). */
    private static final ThreadLocal<long[]> SCAN = ThreadLocal.withInitial(() -> new long[1]);

    private final DensityFunction wrapped;
    /** Per thread: scan number, x, z, value. */
    private final ThreadLocal<double[]> last = ThreadLocal.withInitial(() -> new double[] {-1, Double.NaN, Double.NaN, 0});

    /**
     * Wrap a 2D function.
     *
     * Args:
     *     wrapped
     *         The function (must not depend on y).
     *
     * Returns:
     *     The cache.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    ColumnCache(
            DensityFunction wrapped
    ) {
        this.wrapped = wrapped;
    }

    /**
     * Wrap every 2D cache marker (flat_cache, cache_2d) of a function tree.
     *
     * Args:
     *     function
     *         The tree.
     *
     * Returns:
     *     The tree with column caches.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    static DensityFunction wrapAll(
            DensityFunction function
    ) {
        try {
            return wrapTree(function);
        } catch (RuntimeException unsupported) {
            // Functions compiled by other mods (C2ME) cannot be rewritten: use them as they are.
            return function;
        }
    }

    /**
     * Wrap the cache markers of a plain function tree.
     *
     * Args:
     *     function
     *         The tree.
     *
     * Returns:
     *     The tree with column caches.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     RuntimeException
     *         If the tree cannot be rewritten.
     */
    private static DensityFunction wrapTree(
            DensityFunction function
    ) {
        return function.mapAll(node -> {
            if (node instanceof DensityFunctions.MarkerOrMarked marker) {
                String type = String.valueOf((Object) marker.type());

                if (type.equals("FlatCache") || type.equals("Cache2D")) {
                    return new ColumnCache(marker.wrapped());
                }
            }

            return node;
        });
    }

    /**
     * Start a new column scan on this thread: values remembered before are not reused (the
     * valley the terrain is asked for may differ between scans of the same column).
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Advances this thread's scan number.
     *
     * Raises:
     *     None
     */
    static void startScan() {
        SCAN.get()[0]++;
    }

    @Override
    public double compute(
            FunctionContext context
    ) {
        double[] memory = last.get();
        double scan = SCAN.get()[0];
        double x = context.blockX();
        double z = context.blockZ();

        if (memory[0] != scan || memory[1] != x || memory[2] != z) {
            memory[3] = wrapped.compute(context);
            memory[0] = scan;
            memory[1] = x;
            memory[2] = z;
        }

        return memory[3];
    }

    @Override
    public void fillArray(
            double[] values,
            ContextProvider provider
    ) {
        provider.fillAllDirectly(values, this);
    }

    @Override
    public DensityFunction mapChildren(
            Visitor visitor
    ) {
        return new ColumnCache(wrapped.mapAll(visitor));
    }

    @Override
    public double minValue() {
        return wrapped.minValue();
    }

    @Override
    public double maxValue() {
        return wrapped.maxValue();
    }

    @Override
    public KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return wrapped.codec();
    }
}

package net.lithodeltas.delta;

/**
 * Small deterministic random generator (SplitMix64).
 *
 * The same seed always gives the same sequence on every Java version and platform,
 * which keeps a delta seed reproducible in the lab and later in Minecraft.
 */
public final class Rng {

    private static final long GOLDEN_GAMMA = 0x9E3779B97F4A7C15L;

    private long state;

    /**
     * Create a generator.
     *
     * Args:
     *     seed
     *         Starting seed.
     *
     * Returns:
     *     A new generator.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Rng(
            long seed
    ) {
        this.state = seed;
    }

    /**
     * Create an independent generator for one purpose, so adding random calls in one
     * stage never shifts the random values of another stage.
     *
     * Args:
     *     seed
     *         The delta seed.
     *     salt
     *         A fixed number identifying the purpose (for example the stage name hash).
     *
     * Returns:
     *     A new generator for that purpose.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public static Rng derive(
            long seed,
            long salt
    ) {
        long mixed = mix(seed ^ mix(salt + GOLDEN_GAMMA));

        return new Rng(mixed);
    }

    /**
     * Next raw 64-bit value.
     *
     * Args:
     *     None
     *
     * Returns:
     *     A pseudo-random long.
     *
     * Side effects:
     *     Advances the generator state.
     *
     * Raises:
     *     None
     */
    public long nextLong() {
        state += GOLDEN_GAMMA;

        return mix(state);
    }

    /**
     * Next uniform value in [0, 1).
     *
     * Args:
     *     None
     *
     * Returns:
     *     A pseudo-random double.
     *
     * Side effects:
     *     Advances the generator state.
     *
     * Raises:
     *     None
     */
    public double nextDouble() {
        long bits = nextLong() >>> 11;

        return bits * 0x1.0p-53;
    }

    /**
     * Next uniform value in a range.
     *
     * Args:
     *     min
     *         Lower bound (inclusive).
     *     max
     *         Upper bound (exclusive).
     *
     * Returns:
     *     A pseudo-random double in [min, max).
     *
     * Side effects:
     *     Advances the generator state.
     *
     * Raises:
     *     None
     */
    public double range(
            double min,
            double max
    ) {
        return min + (max - min) * nextDouble();
    }

    /**
     * Next integer in a closed range.
     *
     * Args:
     *     min
     *         Lowest value (inclusive).
     *     max
     *         Highest value (inclusive).
     *
     * Returns:
     *     A pseudo-random integer in [min, max].
     *
     * Side effects:
     *     Advances the generator state.
     *
     * Raises:
     *     None
     */
    public int rangeInt(
            int min,
            int max
    ) {
        int span = max - min + 1;
        int offset = (int) Math.floor(nextDouble() * span);

        return min + Math.min(offset, span - 1);
    }

    /**
     * Mix bits of a 64-bit value (SplitMix64 finalizer).
     *
     * Args:
     *     value
     *         Value to mix.
     *
     * Returns:
     *     The mixed value.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    static long mix(
            long value
    ) {
        long z = value;

        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;

        return z ^ (z >>> 31);
    }
}

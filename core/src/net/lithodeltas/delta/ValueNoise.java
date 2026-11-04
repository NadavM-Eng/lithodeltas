package net.lithodeltas.delta;

/**
 * Seeded smooth 1D/2D value noise with fractal octaves.
 *
 * Used for natural irregularity: coastline wobble, island edges, marsh patches.
 * Output of {@link #fbm2} is roughly in [-1, 1].
 */
public final class ValueNoise {

    private final long seed;

    /**
     * Create a noise field.
     *
     * Args:
     *     seed
     *         Seed for this field. Different seeds give unrelated patterns.
     *
     * Returns:
     *     A new noise field.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public ValueNoise(
            long seed
    ) {
        this.seed = seed;
    }

    /**
     * Fractal 2D noise.
     *
     * Args:
     *     x
     *         Sample x in blocks.
     *     z
     *         Sample z in blocks.
     *     scale
     *         Feature size in blocks of the first octave.
     *     octaves
     *         Number of octaves to add (each half the size and half the strength).
     *
     * Returns:
     *     Noise value, roughly in [-1, 1].
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public double fbm2(
            double x,
            double z,
            double scale,
            int octaves
    ) {
        double total = 0;
        double amplitude = 1;
        double amplitudeSum = 0;
        double frequency = 1.0 / scale;

        for (int octave = 0; octave < octaves; octave++) {
            double sample = sample2(x * frequency, z * frequency, octave);

            total += sample * amplitude;
            amplitudeSum += amplitude;

            amplitude *= 0.5;
            frequency *= 2.0;
        }

        return total / amplitudeSum;
    }

    /**
     * Fractal 1D noise.
     *
     * Args:
     *     t
     *         Sample position.
     *     scale
     *         Feature size of the first octave.
     *     octaves
     *         Number of octaves.
     *
     * Returns:
     *     Noise value, roughly in [-1, 1].
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public double fbm1(
            double t,
            double scale,
            int octaves
    ) {
        return fbm2(t, 17.31, scale, octaves);
    }

    /**
     * One octave of smoothly interpolated lattice noise.
     *
     * Args:
     *     x
     *         Lattice-space x.
     *     z
     *         Lattice-space z.
     *     octave
     *         Octave index, used to decorrelate octaves.
     *
     * Returns:
     *     Value in [-1, 1].
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private double sample2(
            double x,
            double z,
            int octave
    ) {
        long cellX = (long) Math.floor(x);
        long cellZ = (long) Math.floor(z);

        double fracX = smooth(x - cellX);
        double fracZ = smooth(z - cellZ);

        double corner00 = lattice(cellX, cellZ, octave);
        double corner10 = lattice(cellX + 1, cellZ, octave);
        double corner01 = lattice(cellX, cellZ + 1, octave);
        double corner11 = lattice(cellX + 1, cellZ + 1, octave);

        double top = corner00 + (corner10 - corner00) * fracX;
        double bottom = corner01 + (corner11 - corner01) * fracX;

        return top + (bottom - top) * fracZ;
    }

    /**
     * Random value at one lattice corner.
     *
     * Args:
     *     cellX
     *         Lattice x.
     *     cellZ
     *         Lattice z.
     *     octave
     *         Octave index.
     *
     * Returns:
     *     Value in [-1, 1].
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private double lattice(
            long cellX,
            long cellZ,
            int octave
    ) {
        long hash = seed;

        hash = Rng.mix(hash ^ (cellX * 0x632BE59BD9B4E019L));
        hash = Rng.mix(hash ^ (cellZ * 0x8CB92BA72F3D8DD7L));
        hash = Rng.mix(hash ^ (octave * 0x9E3779B97F4A7C15L));

        double unit = (hash >>> 11) * 0x1.0p-53;

        return unit * 2.0 - 1.0;
    }

    /**
     * Smoothstep easing for interpolation.
     *
     * Args:
     *     t
     *         Fraction in [0, 1].
     *
     * Returns:
     *     Eased fraction.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static double smooth(
            double t
    ) {
        return t * t * (3 - 2 * t);
    }
}

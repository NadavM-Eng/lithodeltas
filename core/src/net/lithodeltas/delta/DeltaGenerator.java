package net.lithodeltas.delta;

/**
 * Entry point: generate one delta for a seed, retrying until it passes every check.
 *
 * Flow:
 *     1. The delta's shape (inland, reach, outlet count, ...) comes from the seed only.
 *        Attempt 0 lays it out with the seed as given; each retry re-lays the same shape
 *        with a sub-seed derived from (seed, attempt), so results stay reproducible.
 *     2. Each attempt: sample the shape -> plan channels -> build the block map -> validate.
 *     3. Return the first passing attempt. If none passes within validate.max_attempts,
 *        return the attempt with the fewest failures, marked as failed.
 */
public final class DeltaGenerator {

    /** Everything produced for one seed. */
    public record Result(
            long seed,
            int attempt,
            ChannelNetwork network,
            TerrainMap map,
            DeltaValidator.Report report,
            long millis
    ) {
    }

    private final DeltaSettings settings;

    /**
     * Create a generator.
     *
     * Args:
     *     settings
     *         Generator settings.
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
    public DeltaGenerator(
            DeltaSettings settings
    ) {
        this.settings = settings;
    }

    /**
     * Generate a delta for a seed.
     *
     * Args:
     *     seed
     *         Delta seed.
     *
     * Returns:
     *     The result of the first passing attempt (or the best failing one).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When a setting is missing or invalid.
     */
    public Result generate(
            long seed
    ) {
        long started = System.nanoTime();
        int maxAttempts = Math.max(1, settings.integer("validate.max_attempts"));

        Result best = null;

        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            Result result = attempt(seed, attempt, started);

            if (result.report().passed()) {
                return result;
            }

            boolean better = best == null || result.report().failures.size() < best.report().failures.size();

            if (better) {
                best = result;
            }
        }

        return best;
    }

    /**
     * Generate a delta for a seed like generate(seed), but report every attempt as it
     * finishes and stop early when asked (used by the Mod Menu preview, which shows the first
     * attempt at once and the finished delta when it is ready). Without a stop request the
     * result is exactly the result of generate(seed).
     *
     * Args:
     *     seed
     *         Delta seed.
     *     onAttempt
     *         Called with each attempt's result, in order.
     *     stop
     *         Asked before each attempt; true stops and returns the best result so far.
     *
     * Returns:
     *     The result of the first passing attempt, the best failing one, or the best so far
     *     when stopped (null if stopped before the first attempt).
     *
     * Side effects:
     *     Calls onAttempt.
     *
     * Raises:
     *     IllegalArgumentException
     *         When a setting is missing or invalid.
     */
    public Result generate(
            long seed,
            java.util.function.Consumer<Result> onAttempt,
            java.util.function.BooleanSupplier stop
    ) {
        long started = System.nanoTime();
        int maxAttempts = Math.max(1, settings.integer("validate.max_attempts"));

        Result best = null;

        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            if (stop.getAsBoolean()) {
                return best;
            }

            Result result = attempt(seed, attempt, started);
            onAttempt.accept(result);

            if (result.report().passed()) {
                return result;
            }

            boolean better = best == null || result.report().failures.size() < best.report().failures.size();

            if (better) {
                best = result;
            }
        }

        return best;
    }

    /**
     * Run one attempt.
     *
     * Args:
     *     seed
     *         Delta seed.
     *     attempt
     *         Attempt number (0 = first).
     *     started
     *         System.nanoTime() when generation began, for timing.
     *
     * Returns:
     *     The attempt's result.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private Result attempt(
            long seed,
            int attempt,
            long started
    ) {
        long attemptSeed = attempt == 0 ? seed : Rng.derive(seed, 0xA77E0000L + attempt).nextLong();

        DeltaShape shape = DeltaShape.sample(settings, Rng.derive(seed, 0x5A4FEL));
        ChannelNetwork network = new NetworkPlanner(settings, shape, attemptSeed).plan();
        TerrainMap map = new TerrainBuilder(settings, network, attemptSeed).build();
        DeltaValidator.Report report = new DeltaValidator(settings).check(network, map);

        long millis = (System.nanoTime() - started) / 1_000_000;

        report.metrics.put("attempts", attempt + 1);

        return new Result(seed, attempt, network, map, report, millis);
    }
}

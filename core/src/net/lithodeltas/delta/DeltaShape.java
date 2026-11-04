package net.lithodeltas.delta;

/**
 * The per-delta random choices, made once per seed before any channel is drawn.
 *
 * All lengths are in blocks and already include the delta size multiplier.
 * Widths and depths already include the river multipliers.
 */
public record DeltaShape(
        double inland,
        double reach,
        double frontWidth,
        double complexity,
        double inlandComplexity,
        int outletCount,
        double mainOffset,
        double riverAngle,
        double fanAngle,
        double curviness,
        double mainWidthStart,
        double mainWidthEnd,
        double mainDepthStart,
        double mainDepthEnd,
        double branchWidthStart,
        double branchWidthEnd,
        double branchDepthStart,
        double branchDepthEnd,
        double sizeMultiplier
) {

    /**
     * Total length from the first split to the furthest outlet line.
     *
     * Args:
     *     None
     *
     * Returns:
     *     inland + reach in blocks.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public double total() {
        return inland + reach;
    }

    /**
     * Draw the random choices for one delta.
     *
     * Flow:
     *     1. Pick inland start and offshore reach inside their ranges (times delta size).
     *     2. Clamp the total length into its range by adjusting the reach.
     *     3. Pick this delta's complexity (and inland complexity) around the slider values,
 *        then its outlet count.
     *     4. Pick the river's arrival angle; the fan follows part of it (delta.fan_follow).
 *     5. Scale channel widths/depths by the river multipliers.
     *
     * Args:
     *     settings
     *         The generator settings.
     *     rng
     *         Random source for this delta.
     *
     * Returns:
     *     The shape for this delta.
     *
     * Side effects:
     *     Advances rng.
     *
     * Raises:
     *     IllegalArgumentException
     *         When a setting is missing.
     */
    public static DeltaShape sample(
            DeltaSettings settings,
            Rng rng
    ) {
        double size = settings.num("delta.size_multiplier");

        double inland = rng.range(settings.num("delta.inland.min"), settings.num("delta.inland.max")) * size;
        double reach = rng.range(settings.num("delta.reach.min"), settings.num("delta.reach.max")) * size;

        double totalMin = settings.num("delta.total.min") * size;
        double totalMax = settings.num("delta.total.max") * size;
        double total = Math.max(totalMin, Math.min(totalMax, inland + reach));

        reach = total - inland;

        double frontWidthByReach = reach * settings.num("delta.fan_width_ratio");
        double frontWidthMinimum = settings.num("delta.fan_width_min") * size;
        double frontWidth = Math.max(frontWidthMinimum, frontWidthByReach);

        double complexityCenter = settings.num("delta.complexity");
        double complexitySpread = settings.num("delta.complexity_variance");
        double complexity = clamp01(complexityCenter + rng.range(-complexitySpread, complexitySpread));

        double inlandCenter = settings.num("delta.inland_complexity");
        double inlandComplexity = clamp01(inlandCenter + rng.range(-complexitySpread, complexitySpread));

        int outletMin = settings.integer("outlets.min");
        int outletMax = settings.integer("outlets.max");
        double outletJitter = settings.num("outlets.jitter");
        double outletFloat = outletMin + complexity * (outletMax - outletMin) + rng.range(-outletJitter, outletJitter);
        int outletCount = (int) Math.round(Math.max(outletMin, Math.min(outletMax, outletFloat)));

        double mainOffsetLimit = settings.num("delta.main_offset_max");
        double mainOffset = rng.range(-mainOffsetLimit, mainOffsetLimit);

        double riverLimit = Math.toRadians(settings.num("delta.river_angle_max_degrees"));
        double riverAngle = rng.range(-riverLimit, riverLimit);
        double fanAngle = riverAngle * settings.num("delta.fan_follow");

        double curviness = settings.num("curve.curviness");

        double riverSize = settings.num("river.size_multiplier");
        double widthFactor = riverSize * settings.num("river.width_multiplier");
        double depthFactor = riverSize * settings.num("river.depth_multiplier");

        return new DeltaShape(
                inland,
                reach,
                frontWidth,
                complexity,
                inlandComplexity,
                outletCount,
                mainOffset,
                riverAngle,
                fanAngle,
                curviness,
                settings.num("channel.main.width_start") * widthFactor,
                settings.num("channel.main.width_end") * widthFactor,
                settings.num("channel.main.depth_start") * depthFactor,
                settings.num("channel.main.depth_end") * depthFactor,
                settings.num("channel.branch.width_start") * widthFactor,
                settings.num("channel.branch.width_end") * widthFactor,
                settings.num("channel.branch.depth_start") * depthFactor,
                settings.num("channel.branch.depth_end") * depthFactor,
                size
        );
    }

    /**
     * Clamp a value into [0, 1].
     *
     * Args:
     *     value
     *         Input value.
     *
     * Returns:
     *     The clamped value.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static double clamp01(
            double value
    ) {
        return Math.max(0, Math.min(1, value));
    }
}

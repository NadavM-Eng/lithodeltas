package net.lithodeltas.mod;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;

/**
 * Wraps one of the world's terrain functions and blends in the deltas.
 *
 * Kinds:
 *     FINAL       the terrain itself (above 0 = solid); blended toward a surface at the
 *                 delta's height.
 *     SURFACE     the preliminary surface level (used for water and surface decisions);
 *                 blended toward the delta's height.
 *     CONTINENTS  the continents value given to the biome picker; on delta land it is
 *                 blended toward the river's upstream land, so the delta gets that biome.
 *
 * Outside every delta (weight 0) it returns the wrapped function's value unchanged.
 */
public final class DeltaDensity implements DensityFunction {

    /** Which terrain function this wraps. */
    public enum Kind {
        FINAL,
        SURFACE,
        CONTINENTS
    }

    /** Codec for the registered density type lithodeltas:delta (decoded copies pass through). */
    public static final KeyDispatchDataCodec<DeltaDensity> CODEC = KeyDispatchDataCodec.of(
            RecordCodecBuilder.mapCodec(instance -> instance.group(
                    DensityFunction.CODEC.fieldOf("argument").forGetter(DeltaDensity::inner)
            ).apply(instance, inner -> new DeltaDensity(inner, null, Kind.FINAL))));

    private final DensityFunction inner;
    private final DeltaWorld world;
    private final Kind kind;

    /**
     * Create a wrapper.
     *
     * Args:
     *     inner
     *         The wrapped terrain function.
     *     world
     *         The deltas of this world, or null to pass values through.
     *     kind
     *         Which function this is.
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
    public DeltaDensity(
            DensityFunction inner,
            DeltaWorld world,
            Kind kind
    ) {
        this.inner = inner;
        this.world = world;
        this.kind = kind;
    }

    /**
     * The wrapped function.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The inner function.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public DensityFunction inner() {
        return inner;
    }

    /**
     * Value at a block: the real terrain value blended with the delta's.
     *
     * For the terrain itself the delta's surface height (top) is already blended with the
     * real ground height during planning, so here the game mostly just builds that surface;
     * only in a thin outer band (column.blend below 1, where top is about the real height)
     * does it cross back to the real terrain value. Deep below the surface the real terrain
     * is kept (caves).
     *
     * Args:
     *     context
     *         The block position.
     *
     * Returns:
     *     The blended value.
     *
     * Side effects:
     *     May plan the deltas near this block the first time it is asked (cached).
     *
     * Raises:
     *     None
     */
    @Override
    public double compute(
            FunctionContext context
    ) {
        double real = inner.compute(context);

        if (world == null) {
            return real;
        }

        DeltaWorld.Column column = world.column(context.blockX(), context.blockZ());

        if (column.weight() <= 0) {
            return real;
        }

        double target = target(column, context.blockY());

        if (Double.isNaN(target)) {
            return real;
        }

        if (kind != Kind.FINAL) {
            return real + (target - real) * column.weight();
        }

        double deep = world.keepRealBelow();
        int y = context.blockY();

        if (y < Math.min(column.top(), column.realTop()) - deep && column.blend() < 1) {
            return real;
        }

        double limit = world.densityClamp();
        double clamped = Math.max(-limit, Math.min(limit, real));
        double blended = clamped + (target - clamped) * column.blend();

        if (column.carveOnly()) {
            return Math.min(real, blended);
        }

        return blended;
    }

    /**
     * The delta's own value for this function at a block.
     *
     * Args:
     *     column
     *         The delta column.
     *     y
     *         Block y.
     *
     * Returns:
     *     The delta value, or NaN where the delta does not change this function.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private double target(
            DeltaWorld.Column column,
            int y
    ) {
        if (kind == Kind.FINAL) {
            double value = (column.top() + 0.5 - y) * world.densitySlope();

            double limit = world.densityClamp();

            return Math.max(-limit, Math.min(limit, value));
        }

        if (kind == Kind.SURFACE) {
            return column.top() + 1;
        }

        return column.land() ? column.landContinents() : Double.NaN;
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
        return new DeltaDensity(inner.mapAll(visitor), world, kind);
    }

    @Override
    public double minValue() {
        return kind == Kind.FINAL ? Math.min(-1, inner.minValue()) : Math.min(-512, inner.minValue());
    }

    @Override
    public double maxValue() {
        return kind == Kind.FINAL ? Math.max(1, inner.maxValue()) : Math.max(512, inner.maxValue());
    }

    @Override
    public KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return CODEC;
    }
}

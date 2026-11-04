package net.lithodeltas.mod;

import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;

/**
 * Wraps Lithosphere's rivers noise wherever the terrain reads it. Near a delta the value is
 * pulled toward valley_floor_noise (just beside a river), so Lithosphere itself shapes a low
 * river valley around the delta: its own valley slopes and terraces, and no coastal cliffs
 * (Lithosphere switches them off inside river valleys). The real river (values already
 * closer to zero) is left as it is, so its width does not change before the delta begins.
 *
 * The node is added when the noise settings are prepared (before C2ME compiles the terrain);
 * the delta world is attached to its slot once the RandomState exists.
 */
public final class DeltaRiverInput implements DensityFunction {

    /** Holds the delta world of one RandomState (null = no change). */
    public static final class Slot {

        volatile DeltaWorld world;
    }

    /** Codec for lithodeltas:river_input (decoded copies pass values through unchanged). */
    public static final KeyDispatchDataCodec<DeltaRiverInput> CODEC = KeyDispatchDataCodec.of(
            RecordCodecBuilder.mapCodec(instance -> instance.group(
                    DensityFunction.CODEC.fieldOf("argument").forGetter(DeltaRiverInput::inner)
            ).apply(instance, inner -> new DeltaRiverInput(inner, new Slot()))));

    private final DensityFunction inner;
    private final Slot slot;

    /**
     * Create a wrapper.
     *
     * Args:
     *     inner
     *         The rivers noise node.
     *     slot
     *         Where the delta world will be attached.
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
    public DeltaRiverInput(
            DensityFunction inner,
            Slot slot
    ) {
        this.inner = inner;
        this.slot = slot;
    }

    /**
     * The wrapped noise node.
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
     * The slot of this node.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The slot.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Slot slot() {
        return slot;
    }

    /**
     * The rivers noise, pulled toward the valley floor near deltas.
     *
     * Args:
     *     context
     *         Block position.
     *
     * Returns:
     *     The (possibly changed) noise value.
     *
     * Side effects:
     *     May plan nearby deltas the first time (cached).
     *
     * Raises:
     *     None
     */
    @Override
    public double compute(
            FunctionContext context
    ) {
        double value = inner.compute(context);
        DeltaWorld world = slot.world;

        if (world == null) {
            return value;
        }

        double strength = world.valley(context.blockX(), context.blockZ());

        if (strength <= 0) {
            return value;
        }

        double floor = world.valleyFloorNoise();
        double size = Math.abs(value);

        if (size <= floor) {
            return value;
        }

        return Math.signum(value) * (size + (floor - size) * strength);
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
        return new DeltaRiverInput(inner.mapAll(visitor), slot);
    }

    @Override
    public double minValue() {
        return inner.minValue();
    }

    @Override
    public double maxValue() {
        return inner.maxValue();
    }

    @Override
    public KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return CODEC;
    }
}

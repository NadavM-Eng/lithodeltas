package net.lithodeltas.world;

import net.lithodeltas.delta.Vec2;

/**
 * The planner seed of the delta at a river mouth: the world seed mixed with the mouth's
 * position, so the same world always gets the same delta there. Used by the world and by the
 * settings screen's preview of a recorded delta. (Moved unchanged out of DeltaWorld.plan in
 * 0.15.0.)
 */
public final class DeltaSeed {

    /**
     * Not instantiated.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Nothing.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private DeltaSeed() {
    }

    /**
     * The delta seed at a mouth.
     *
     * Args:
     *     worldSeed
     *         The world seed.
     *     position
     *         The mouth position.
     *
     * Returns:
     *     The seed for DeltaGenerator.generate.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public static long of(
            long worldSeed,
            Vec2 position
    ) {
        return worldSeed ^ (Math.round(position.x()) * 341873128712L)
                ^ (Math.round(position.z()) * 132897987541L);
    }
}

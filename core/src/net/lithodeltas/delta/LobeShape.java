package net.lithodeltas.delta;

/**
 * The outline of the new delta land in the sea, in the fan's local frame
 * (coast origin at 0,0; the fan points along +z).
 *
 * Shape: narrow where it leaves the coast, widening seaward, widest at lobe.center of its
 * reach, then a rounded front. The back part (coast -> widest point) uses its own roundness,
 * so the flanks can run almost straight out from the coast, like a fan or bell.
 *
 * Planner and terrain use the same class, so outlets always sit on the land's own edge.
 */
public final class LobeShape {

    private final double halfWidth;
    private final double center;
    private final double forward;
    private final double backward;
    private final double frontRoundness;
    private final double backRoundness;

    /**
     * Build a lobe from settings.
     *
     * Args:
     *     settings
     *         Uses lobe.center, lobe.coast_width, lobe.roundness and lobe.back_roundness.
     *     halfWidth
     *         Half of the widest width in blocks.
     *     reach
     *         Distance from the coast to the front in blocks.
     *
     * Returns:
     *     A new lobe.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When a setting is missing.
     */
    public LobeShape(
            DeltaSettings settings,
            double halfWidth,
            double reach
    ) {
        this.halfWidth = halfWidth;
        this.frontRoundness = settings.num("lobe.roundness");
        this.backRoundness = settings.num("lobe.back_roundness");

        this.center = reach * settings.num("lobe.center");
        this.forward = Math.max(1, reach - center);

        double coastWidth = Math.max(0.02, Math.min(0.98, settings.num("lobe.coast_width")));
        double coastRatio = Math.pow(1 - Math.pow(coastWidth, backRoundness), 1.0 / backRoundness);

        this.backward = Math.max(1, center / Math.max(1e-6, coastRatio));
    }

    /**
     * Normalized "how far out" value: below 1 inside, 1 on the edge, above 1 outside.
     *
     * Args:
     *     local
     *         Point in the local frame.
     *
     * Returns:
     *     The super-ellipse norm (very large behind the coast).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public double norm(
            Vec2 local
    ) {
        if (local.z() < 0) {
            return 1e9;
        }

        double along = local.z() - center;
        boolean front = along >= 0;
        double length = front ? forward : backward;
        double exponent = front ? frontRoundness : backRoundness;

        double across = Math.pow(Math.abs(local.x()) / halfWidth, exponent);
        double out = Math.pow(Math.abs(along) / length, exponent);

        return Math.pow(across + out, 1.0 / exponent);
    }

    /**
     * Approximate distance inside the edge.
     *
     * Args:
     *     local
     *         Point in the local frame.
     *
     * Returns:
     *     Blocks inside the edge (negative outside).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public double distanceInside(
            Vec2 local
    ) {
        if (local.z() < 0) {
            return -1e9;
        }

        double along = local.z() - center;
        double length = along >= 0 ? forward : backward;

        return (1 - norm(local)) * Math.min(halfWidth, length);
    }

    /**
     * Edge point in a direction from the coast origin.
     *
     * Args:
     *     angle
     *         Radians from the fan axis; negative is left, positive is right.
     *
     * Returns:
     *     The point where a ray from the origin leaves the lobe.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Vec2 edge(
            double angle
    ) {
        Vec2 direction = new Vec2(Math.sin(angle), Math.cos(angle));
        double low = 0;
        double high = (center + forward + halfWidth) * 2;

        for (int step = 0; step < 50; step++) {
            double middle = (low + high) / 2;

            if (norm(direction.scale(middle)) < 1) {
                low = middle;
            } else {
                high = middle;
            }
        }

        return direction.scale(low);
    }

    /**
     * Outward direction of the edge at a point.
     *
     * Args:
     *     point
     *         A point on (or near) the edge, local frame.
     *
     * Returns:
     *     Unit outward normal.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Vec2 outward(
            Vec2 point
    ) {
        double step = 0.5;
        double dx = norm(point.add(new Vec2(step, 0))) - norm(point.sub(new Vec2(step, 0)));
        double dz = norm(point.add(new Vec2(0, step))) - norm(point.sub(new Vec2(0, step)));

        if (point.z() - step < 0) {
            dz = (norm(point.add(new Vec2(0, step))) - norm(point)) * 2;
        }

        return new Vec2(dx, dz).normalized();
    }
}

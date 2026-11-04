package net.lithodeltas.delta;

/**
 * Immutable 2D point or direction in block coordinates.
 *
 * Coordinate convention used across the engine:
 *     x
 *         Lateral position. Negative is left, positive is right (looking out to sea).
 *     z
 *         Seaward position. The original coastline is near z = 0, land is z < 0, sea is z > 0.
 */
public record Vec2(
        double x,
        double z
) {

    /**
     * Add another vector.
     *
     * Args:
     *     other
     *         Vector to add.
     *
     * Returns:
     *     The sum as a new vector.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Vec2 add(
            Vec2 other
    ) {
        return new Vec2(x + other.x, z + other.z);
    }

    /**
     * Subtract another vector.
     *
     * Args:
     *     other
     *         Vector to subtract.
     *
     * Returns:
     *     This minus other, as a new vector.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Vec2 sub(
            Vec2 other
    ) {
        return new Vec2(x - other.x, z - other.z);
    }

    /**
     * Multiply by a scalar.
     *
     * Args:
     *     factor
     *         Scale factor.
     *
     * Returns:
     *     The scaled vector.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Vec2 scale(
            double factor
    ) {
        return new Vec2(x * factor, z * factor);
    }

    /**
     * Length of this vector.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Euclidean length in blocks.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public double length() {
        return Math.sqrt(x * x + z * z);
    }

    /**
     * Distance to another point.
     *
     * Args:
     *     other
     *         The other point.
     *
     * Returns:
     *     Euclidean distance in blocks.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public double distance(
            Vec2 other
    ) {
        double dx = x - other.x;
        double dz = z - other.z;

        return Math.sqrt(dx * dx + dz * dz);
    }

    /**
     * Unit-length copy of this vector.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The normalized vector, or (0, 1) when this vector has zero length.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Vec2 normalized() {
        double length = length();

        if (length < 1e-9) {
            return new Vec2(0, 1);
        }

        return new Vec2(x / length, z / length);
    }

    /**
     * Rotate by an angle.
     *
     * Args:
     *     radians
     *         Rotation angle. Positive turns from +z toward +x (to the right, looking seaward).
     *
     * Returns:
     *     The rotated vector.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Vec2 rotate(
            double radians
    ) {
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);

        double rotatedX = x * cos + z * sin;
        double rotatedZ = -x * sin + z * cos;

        return new Vec2(rotatedX, rotatedZ);
    }

    /**
     * Perpendicular direction (90 degrees to the right of this direction).
     *
     * Args:
     *     None
     *
     * Returns:
     *     The perpendicular vector with the same length.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Vec2 perpendicular() {
        return new Vec2(z, -x);
    }

    /**
     * Linear interpolation between two points.
     *
     * Args:
     *     from
     *         Start point (t = 0).
     *     to
     *         End point (t = 1).
     *     t
     *         Interpolation fraction.
     *
     * Returns:
     *     The interpolated point.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public static Vec2 lerp(
            Vec2 from,
            Vec2 to,
            double t
    ) {
        double x = from.x + (to.x - from.x) * t;
        double z = from.z + (to.z - from.z) * t;

        return new Vec2(x, z);
    }
}

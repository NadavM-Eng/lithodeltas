package net.lithodeltas.delta;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds natural-looking channel centerlines between two fixed points.
 *
 * Flow:
 *     1. A cubic Bezier gives a smooth base path that leaves in the start direction
 *        and arrives in the end direction.
 *     2. A gentle sideways meander (one main wave plus a weaker secondary wave) is added.
 *        Its wavelength is never shorter than curve.min_wave_fraction of the channel length,
 *        so short channels bend once instead of zigzagging. It fades to zero at both ends,
 *        so the fork and the outlet stay exactly where they were planned.
 *     3. The result is resampled to points about one block apart.
 */
public final class CurveBuilder {

    private final double amplitudeRatio;
    private final double maxAmplitude;
    private final double wavelengthMin;
    private final double wavelengthMax;
    private final double handleRatio;
    private final double step;
    private final double secondaryShare;
    private final double minWaveFraction;

    /**
     * Create a builder from settings.
     *
     * Args:
     *     settings
     *         Uses curve.amplitude_ratio, curve.max_amplitude, curve.wavelength_min,
     *         curve.wavelength_max, curve.handle_ratio, curve.sample_step,
     *         curve.secondary_share and curve.min_wave_fraction.
     *     curviness
     *         Multiplier on the meander amplitude (lab slider "curviness").
     *
     * Returns:
     *     A new builder.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When a setting is missing.
     */
    public CurveBuilder(
            DeltaSettings settings,
            double curviness
    ) {
        this.amplitudeRatio = settings.num("curve.amplitude_ratio") * curviness;
        this.maxAmplitude = settings.num("curve.max_amplitude") * curviness;
        this.wavelengthMin = settings.num("curve.wavelength_min");
        this.wavelengthMax = settings.num("curve.wavelength_max");
        this.handleRatio = settings.num("curve.handle_ratio");
        this.step = settings.num("curve.sample_step");
        this.secondaryShare = settings.num("curve.secondary_share");
        this.minWaveFraction = settings.num("curve.min_wave_fraction");
    }

    /**
     * Build one curved centerline.
     *
     * Args:
     *     start
     *         First point (for a branch, the fork point).
     *     startDirection
     *         Unit direction the channel leaves in.
     *     end
     *         Last point (outlet or join point).
     *     endDirection
     *         Unit direction the channel arrives in.
     *     rng
     *         Random source for meander phase and wavelength.
     *
     * Returns:
     *     Points about one block apart, from start to end inclusive.
     *
     * Side effects:
     *     Advances rng.
     *
     * Raises:
     *     None
     */
    public List<Vec2> build(
            Vec2 start,
            Vec2 startDirection,
            Vec2 end,
            Vec2 endDirection,
            Rng rng
    ) {
        double distance = start.distance(end);
        double handle = distance * handleRatio;

        Vec2 control1 = start.add(startDirection.scale(handle));
        Vec2 control2 = end.sub(endDirection.scale(handle));

        List<Vec2> base = sampleBezier(start, control1, control2, end, distance);

        double amplitude = Math.min(maxAmplitude, distance * amplitudeRatio);
        double shortest = distance * minWaveFraction;
        double wavelength1 = Math.max(shortest, rng.range(wavelengthMin, wavelengthMax));
        double wavelength2 = wavelength1 * rng.range(0.45, 0.7);
        double phase1 = rng.range(0, Math.PI * 2);
        double phase2 = rng.range(0, Math.PI * 2);

        List<Vec2> meandered = addMeander(base, amplitude, wavelength1, wavelength2, phase1, phase2, secondaryShare);

        return resample(meandered, step);
    }

    /**
     * Sample a cubic Bezier densely.
     *
     * Args:
     *     p0
     *         Start point.
     *     p1
     *         First control point.
     *     p2
     *         Second control point.
     *     p3
     *         End point.
     *     approximateLength
     *         Rough length used to choose the sample count.
     *
     * Returns:
     *     Dense points along the curve.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static List<Vec2> sampleBezier(
            Vec2 p0,
            Vec2 p1,
            Vec2 p2,
            Vec2 p3,
            double approximateLength
    ) {
        int samples = Math.max(8, (int) Math.ceil(approximateLength * 3));
        List<Vec2> result = new ArrayList<>(samples + 1);

        for (int sample = 0; sample <= samples; sample++) {
            double t = sample / (double) samples;
            double u = 1 - t;

            double weight0 = u * u * u;
            double weight1 = 3 * u * u * t;
            double weight2 = 3 * u * t * t;
            double weight3 = t * t * t;

            double x = weight0 * p0.x() + weight1 * p1.x() + weight2 * p2.x() + weight3 * p3.x();
            double z = weight0 * p0.z() + weight1 * p1.z() + weight2 * p2.z() + weight3 * p3.z();

            result.add(new Vec2(x, z));
        }

        return result;
    }

    /**
     * Push points sideways by a fading two-wave meander.
     *
     * Args:
     *     base
     *         Dense base curve.
     *     amplitude
     *         Largest sideways offset in blocks.
     *     wavelength1
     *         Main wave length in blocks.
     *     wavelength2
     *         Secondary wave length in blocks.
     *     phase1
     *         Main wave phase in radians.
     *     phase2
     *         Secondary wave phase in radians.
     *     secondaryShare
     *         Strength of the secondary wave relative to the main one (small = fewer wiggles).
     *
     * Returns:
     *     The offset curve.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static List<Vec2> addMeander(
            List<Vec2> base,
            double amplitude,
            double wavelength1,
            double wavelength2,
            double phase1,
            double phase2,
            double secondaryShare
    ) {
        double[] arc = arcLengths(base);
        double total = arc[arc.length - 1];
        List<Vec2> result = new ArrayList<>(base.size());

        for (int index = 0; index < base.size(); index++) {
            double fraction = total > 0 ? arc[index] / total : 0;
            double envelope = envelope(fraction);

            double wave1 = Math.sin(arc[index] / wavelength1 * Math.PI * 2 + phase1);
            double wave2 = Math.sin(arc[index] / wavelength2 * Math.PI * 2 + phase2) * secondaryShare;
            double offset = amplitude * envelope * (wave1 + wave2);

            Vec2 tangent = localTangent(base, index);
            Vec2 side = tangent.perpendicular();

            result.add(base.get(index).add(side.scale(offset)));
        }

        return result;
    }

    /**
     * Fade-in / fade-out weight so the curve keeps its exact end points and directions.
     *
     * Args:
     *     fraction
     *         Position along the curve, 0 to 1.
     *
     * Returns:
     *     Weight from 0 (ends) to 1 (middle).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static double envelope(
            double fraction
    ) {
        double rise = smoothstep(0.0, 0.25, fraction);
        double fall = 1.0 - smoothstep(0.8, 1.0, fraction);

        return rise * fall;
    }

    /**
     * Smoothstep between two edges.
     *
     * Args:
     *     edge0
     *         Where the result is 0.
     *     edge1
     *         Where the result is 1.
     *     value
     *         Input value.
     *
     * Returns:
     *     Smoothly interpolated value in [0, 1].
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    static double smoothstep(
            double edge0,
            double edge1,
            double value
    ) {
        double t = (value - edge0) / (edge1 - edge0);
        t = Math.max(0, Math.min(1, t));

        return t * t * (3 - 2 * t);
    }

    /**
     * Direction of a polyline at one point.
     *
     * Args:
     *     line
     *         The polyline.
     *     index
     *         Point index.
     *
     * Returns:
     *     Unit tangent.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static Vec2 localTangent(
            List<Vec2> line,
            int index
    ) {
        int before = Math.max(0, index - 1);
        int after = Math.min(line.size() - 1, index + 1);

        return line.get(after).sub(line.get(before)).normalized();
    }

    /**
     * Cumulative length at each point of a polyline.
     *
     * Args:
     *     line
     *         The polyline.
     *
     * Returns:
     *     Array of distances from the first point.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    static double[] arcLengths(
            List<Vec2> line
    ) {
        double[] arc = new double[line.size()];

        for (int index = 1; index < line.size(); index++) {
            arc[index] = arc[index - 1] + line.get(index).distance(line.get(index - 1));
        }

        return arc;
    }

    /**
     * Resample a polyline to evenly spaced points.
     *
     * Args:
     *     line
     *         Dense polyline.
     *     spacing
     *         Wanted distance between points in blocks.
     *
     * Returns:
     *     Evenly spaced points, including the exact last point.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    static List<Vec2> resample(
            List<Vec2> line,
            double spacing
    ) {
        double[] arc = arcLengths(line);
        double total = arc[arc.length - 1];
        int count = Math.max(2, (int) Math.round(total / spacing) + 1);
        List<Vec2> result = new ArrayList<>(count);

        int segment = 0;

        for (int sample = 0; sample < count; sample++) {
            double target = total * sample / (count - 1);

            while (segment < arc.length - 2 && arc[segment + 1] < target) {
                segment++;
            }

            double segmentLength = arc[segment + 1] - arc[segment];
            double t = segmentLength > 0 ? (target - arc[segment]) / segmentLength : 0;

            result.add(Vec2.lerp(line.get(segment), line.get(segment + 1), t));
        }

        return result;
    }
}

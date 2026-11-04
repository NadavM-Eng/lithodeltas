package net.lithodeltas.delta;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Automatic checks that turn the user's design rules into pass/fail tests.
 *
 * Checks:
 *     outlets          3–5 main outlets (outlets.min .. outlets.max).
 *     land_gap         Channels that are not directly connected keep a land gap
 *                      (spacing.min_land_gap) — this also catches crossings and tangles.
 *     taper            Every branch narrows toward the sea (except the short widening
 *                      after a merge) and starts narrower than its parent.
 *     smoothness       No sharp kinks (tightest bend radius at least validate.min_bend_radius)
 *                      and no zigzag (total turning per 100 blocks at most
 *                      validate.max_turn_per_100 degrees). Added from the user's
 *                      "zigzag" / "sharp corners" rejections.
 *     sea_connection   Every channel block is connected by water to the open sea.
 *     island_height    No delta land is higher than island.max_height above water.
 */
public final class DeltaValidator {

    /** Result of all checks. */
    public static final class Report {

        public final List<String> failures = new ArrayList<>();
        public final Map<String, Object> metrics = new LinkedHashMap<>();

        /**
         * Whether every check passed.
         *
         * Args:
         *     None
         *
         * Returns:
         *     True when there are no failures.
         *
         * Side effects:
         *     None
         *
         * Raises:
         *     None
         */
        public boolean passed() {
            return failures.isEmpty();
        }
    }

    private final DeltaSettings settings;

    /**
     * Create a validator.
     *
     * Args:
     *     settings
     *         Generator settings (limits come from here).
     *
     * Returns:
     *     A new validator.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public DeltaValidator(
            DeltaSettings settings
    ) {
        this.settings = settings;
    }

    /**
     * Run all checks.
     *
     * Args:
     *     network
     *         The planned channels.
     *     map
     *         The built block map.
     *
     * Returns:
     *     The report with failures and measurements.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Report check(
            ChannelNetwork network,
            TerrainMap map
    ) {
        Report report = new Report();

        checkOutlets(network, report);
        checkLandGap(network, report);
        checkTaper(network, report);
        checkSmoothness(network, report);
        checkSeaConnection(map, report);
        checkIslandHeight(map, report);
        measure(network, map, report);

        return report;
    }

    /**
     * Check the number of sea outlets.
     *
     * Args:
     *     network
     *         The planned channels.
     *     report
     *         Report to add results to.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May add a failure.
     *
     * Raises:
     *     None
     */
    private void checkOutlets(
            ChannelNetwork network,
            Report report
    ) {
        int outlets = network.outletCount();
        int minimum = settings.integer("outlets.min");
        int maximum = settings.integer("outlets.max");

        if (outlets < minimum || outlets > maximum) {
            report.failures.add("outlets: " + outlets + " (wanted " + minimum + "-" + maximum + ")");
        }
    }

    /**
     * Check that unconnected channels keep a land gap between them.
     *
     * Args:
     *     network
     *         The planned channels.
     *     report
     *         Report to add results to.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May add a failure.
     *
     * Raises:
     *     None
     */
    private void checkLandGap(
            ChannelNetwork network,
            Report report
    ) {
        double gap = settings.num("spacing.min_land_gap");
        double junctionRadius = settings.num("spacing.junction_radius");
        double maxHalfWidth = network.shape.mainWidthStart() / 2.0;

        PointIndex index = new PointIndex(8);

        for (Channel channel : network.channels) {
            if (channel.kind != Channel.Kind.CREEK) {
                index.addChannel(channel);
            }
        }

        int violations = 0;
        Vec2 firstProblem = null;

        for (Channel channel : network.channels) {
            if (channel.kind == Channel.Kind.CREEK) {
                continue;
            }

            int from = channel.kind == Channel.Kind.MAIN ? channel.deltaStartIndex : 0;

            for (int point = from; point < channel.size(); point += 2) {
                Vec2 position = channel.points.get(point);
                double halfWidth = channel.width[point] / 2.0;

                for (PointIndex.Entry entry : index.near(position, halfWidth + maxHalfWidth + gap)) {
                    if (entry.channelId() == channel.id) {
                        continue;
                    }

                    Channel other = network.channel(entry.channelId());

                    if (network.nearJunction(channel, other, position, junctionRadius)) {
                        continue;
                    }

                    double clearance = entry.point().distance(position) - entry.halfWidth() - halfWidth;

                    if (clearance < gap) {
                        violations++;

                        if (firstProblem == null) {
                            firstProblem = position;
                        }
                    }
                }
            }
        }

        if (violations > 0) {
            String where = String.format("(%.0f, %.0f)", firstProblem.x(), firstProblem.z());
            report.failures.add("land_gap: channels too close or crossing near " + where);
        }
    }

    /**
     * Check that branches narrow toward the sea and start narrower than their parent.
     *
     * Args:
     *     network
     *         The planned channels.
     *     report
     *         Report to add results to.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May add failures.
     *
     * Raises:
     *     None
     */
    private void checkTaper(
            ChannelNetwork network,
            Report report
    ) {
        double allowance = settings.num("rejoin.rise_distance") + settings.num("rejoin.recovery_distance");

        for (Channel channel : network.channels) {
            if (channel.kind != Channel.Kind.BRANCH) {
                continue;
            }

            Channel parent = network.channel(channel.parentId);

            if (channel.width[0] >= parent.width[channel.parentIndex]) {
                report.failures.add("taper: branch " + channel.id + " starts as wide as its parent");
            }

            List<Integer> joins = joinIndexesOn(network, channel);

            for (int point = 1; point < channel.size(); point++) {
                boolean inWidening = false;

                for (int join : joins) {
                    if (point >= join && point <= join + allowance) {
                        inWidening = true;
                    }
                }

                if (!inWidening && channel.width[point] > channel.width[point - 1] + 1e-6) {
                    report.failures.add("taper: branch " + channel.id + " widens toward the sea");
                    break;
                }
            }
        }
    }

    /**
     * Check that channels curve smoothly: no sharp kinks and no zigzag.
     *
     * The heading is compared over a short window (validate.bend_window points) along each
     * channel. The bend radius is window / turn angle; the zigzag score adds up all turning
     * and scales it to degrees per 100 blocks. Marsh creeks are skipped.
     *
     * Args:
     *     network
     *         The planned channels.
     *     report
     *         Report to add results to.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May add failures; adds the metrics sharpest_bend and turning_per_100.
     *
     * Raises:
     *     None
     */
    private void checkSmoothness(
            ChannelNetwork network,
            Report report
    ) {
        int window = settings.integer("validate.bend_window");
        double minRadius = settings.num("validate.min_bend_radius");
        double maxTurning = settings.num("validate.max_turn_per_100");

        double sharpest = Double.MAX_VALUE;
        double worstTurning = 0;

        for (Channel channel : network.channels) {
            if (channel.kind == Channel.Kind.CREEK) {
                continue;
            }

            int last = channel.size() - 1 - channel.mouthPoints - window;
            double turningSum = 0;
            int samples = 0;

            for (int point = window; point <= last; point++) {
                double turn = Math.abs(turnAngle(channel, point, window));

                if (turn > 1e-6) {
                    sharpest = Math.min(sharpest, window / turn);
                }

                turningSum += turn / window;
                samples++;
            }

            if (samples > 0) {
                double perHundred = Math.toDegrees(turningSum * 100.0 / samples);
                worstTurning = Math.max(worstTurning, perHundred);
            }
        }

        if (sharpest < minRadius) {
            report.failures.add(String.format("smoothness: sharp bend (radius %.1f, minimum %.1f)", sharpest, minRadius));
        }

        if (worstTurning > maxTurning) {
            report.failures.add(String.format("smoothness: zigzag (%.0f° turning per 100 blocks, maximum %.0f)", worstTurning, maxTurning));
        }

        report.metrics.put("sharpest_bend", sharpest == Double.MAX_VALUE ? null : Math.round(sharpest * 10) / 10.0);
        report.metrics.put("turning_per_100", Math.round(worstTurning));
    }

    /**
     * Signed change of heading around a point.
     *
     * Args:
     *     channel
     *         The channel.
     *     point
     *         Center point index (must have window points on both sides).
     *     window
     *         Points to look back and ahead.
     *
     * Returns:
     *     Turn angle in radians, between -pi and pi.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static double turnAngle(
            Channel channel,
            int point,
            int window
    ) {
        Vec2 before = channel.points.get(point - window);
        Vec2 middle = channel.points.get(point);
        Vec2 after = channel.points.get(point + window);

        double headingIn = Math.atan2(middle.x() - before.x(), middle.z() - before.z());
        double headingOut = Math.atan2(after.x() - middle.x(), after.z() - middle.z());
        double turn = headingOut - headingIn;

        while (turn > Math.PI) {
            turn -= 2 * Math.PI;
        }

        while (turn < -Math.PI) {
            turn += 2 * Math.PI;
        }

        return turn;
    }

    /**
     * Find where merge links enter a channel.
     *
     * Args:
     *     network
     *         The planned channels.
     *     receiver
     *         Channel that may receive links.
     *
     * Returns:
     *     Join point indexes (empty when no link enters it).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static List<Integer> joinIndexesOn(
            ChannelNetwork network,
            Channel receiver
    ) {
        List<Integer> joins = new ArrayList<>();

        for (Channel channel : network.channels) {
            if (channel.kind == Channel.Kind.REJOIN && channel.receiverId == receiver.id) {
                joins.add(channel.receiverIndex);
            }
        }

        return joins;
    }

    /**
     * Check that every channel block connects by water to the open sea.
     *
     * Args:
     *     map
     *         The built block map.
     *     report
     *         Report to add results to.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May add a failure.
     *
     * Raises:
     *     None
     */
    private void checkSeaConnection(
            TerrainMap map,
            Report report
    ) {
        boolean[] reached = new boolean[map.width * map.depth];
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        int lastRow = map.depth - 1;

        for (int column = 0; column < map.width; column++) {
            int index = map.index(column, lastRow);

            if (map.surface[index] == TerrainMap.SEA) {
                reached[index] = true;
                queue.add(index);
            }
        }

        int[] stepColumn = {1, -1, 0, 0};
        int[] stepRow = {0, 0, 1, -1};

        while (!queue.isEmpty()) {
            int index = queue.poll();
            int column = index % map.width;
            int row = index / map.width;

            for (int direction = 0; direction < 4; direction++) {
                int nextColumn = column + stepColumn[direction];
                int nextRow = row + stepRow[direction];

                if (!map.inside(nextColumn, nextRow)) {
                    continue;
                }

                int next = map.index(nextColumn, nextRow);
                byte surface = map.surface[next];
                boolean flows = surface == TerrainMap.SEA || surface == TerrainMap.CHANNEL;

                if (flows && !reached[next]) {
                    reached[next] = true;
                    queue.add(next);
                }
            }
        }

        int cut = 0;

        for (int index = 0; index < reached.length; index++) {
            if (map.surface[index] == TerrainMap.CHANNEL && !reached[index]) {
                cut++;
            }
        }

        if (cut > 0) {
            report.failures.add("sea_connection: " + cut + " channel blocks not connected to the sea");
        }
    }

    /**
     * Check the island height limit.
     *
     * Args:
     *     map
     *         The built block map.
     *     report
     *         Report to add results to.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May add a failure.
     *
     * Raises:
     *     None
     */
    private void checkIslandHeight(
            TerrainMap map,
            Report report
    ) {
        int limit = settings.integer("island.max_height");
        int highest = 0;

        for (int index = 0; index < map.surface.length; index++) {
            boolean deltaGround = map.region[index] != TerrainMap.REGION_MAINLAND && !map.isWater(index);

            if (deltaGround) {
                highest = Math.max(highest, map.height[index]);
            }
        }

        if (highest > limit) {
            report.failures.add("island_height: " + highest + " blocks (limit " + limit + ")");
        }

        report.metrics.put("highest_island", highest);
    }

    /**
     * Record measurements shown in the lab.
     *
     * Args:
     *     network
     *         The planned channels.
     *     map
     *         The built block map.
     *     report
     *         Report to add measurements to.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Adds metrics.
     *
     * Raises:
     *     None
     */
    private void measure(
            ChannelNetwork network,
            TerrainMap map,
            Report report
    ) {
        DeltaShape shape = network.shape;

        report.metrics.put("inland", Math.round(shape.inland()));
        report.metrics.put("reach", Math.round(shape.reach()));
        report.metrics.put("total", Math.round(shape.total()));
        report.metrics.put("front_width", Math.round(shape.frontWidth()));
        report.metrics.put("complexity", Math.round(shape.complexity() * 100) / 100.0);
        report.metrics.put("outlets", network.outletCount());
        report.metrics.put("branches", network.count(Channel.Kind.BRANCH));
        report.metrics.put("rejoins", network.count(Channel.Kind.REJOIN));
        report.metrics.put("creeks", network.count(Channel.Kind.CREEK));

        int deltaCells = 0;
        int marshCells = 0;
        int barCells = 0;

        for (int index = 0; index < map.surface.length; index++) {
            if (map.region[index] == TerrainMap.REGION_DELTA && !map.isWater(index)) {
                deltaCells++;
            }

            if (map.surface[index] == TerrainMap.MARSH || map.surface[index] == TerrainMap.POND) {
                marshCells++;
            }

            if (map.region[index] == TerrainMap.REGION_BAR) {
                barCells++;
            }
        }

        report.metrics.put("delta_land_blocks", deltaCells);
        report.metrics.put("marsh_percent", deltaCells == 0 ? 0 : Math.round(100.0 * marshCells / deltaCells));
        report.metrics.put("bar_blocks", barCells);
    }
}

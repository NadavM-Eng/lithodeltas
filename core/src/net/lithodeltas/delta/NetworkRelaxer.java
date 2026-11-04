package net.lithodeltas.delta;

import java.util.List;

/**
 * Gently pushes channels apart where they come closer than the wanted land gap.
 *
 * Flow (repeated a few dozen times, stops early when nothing is too close):
 *     1. For each centerline point, find nearby points of channels it is not connected to.
 *     2. If the land gap between them is too small, push the point sideways away from it
 *        (at most relax.max_step per round and relax.max_total in all).
 *     3. Fork points, the first/last stretch of each channel and the outlets stay fixed,
 *        so the planned topology and outlet spacing do not change.
 *     4. Smooth the moved points so channels stay natural curves.
 *     5. Re-attach each branch start to its (possibly moved) fork point on the parent.
 *     6. Finish with relax.final_smoothing extra smoothing passes to remove small kinks.
 *
 * This only tidies spacing. Channels that truly cross are left to the validator,
 * which then rejects the layout and the generator retries.
 */
public final class NetworkRelaxer {

    private final ChannelNetwork network;
    private final double gap;
    private final double junctionRadius;
    private final int iterations;
    private final double anchorLength;
    private final double maxStep;
    private final double maxTotal;
    private final int finalSmoothing;
    private Vec2[][] original;

    /**
     * Create a relaxer.
     *
     * Args:
     *     settings
     *         Uses spacing.min_land_gap, spacing.junction_radius and the relax.* keys
     *         (extra_gap, iterations, anchor_length, max_step, max_total, final_smoothing).
     *     network
     *         Network to relax (main shaft and branches).
     *
     * Returns:
     *     A new relaxer.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When a setting is missing.
     */
    public NetworkRelaxer(
            DeltaSettings settings,
            ChannelNetwork network
    ) {
        this.network = network;
        this.gap = settings.num("spacing.min_land_gap") + settings.num("relax.extra_gap");
        this.junctionRadius = settings.num("spacing.junction_radius");
        this.iterations = settings.integer("relax.iterations");
        this.anchorLength = settings.num("relax.anchor_length");
        this.maxStep = settings.num("relax.max_step");
        this.maxTotal = settings.num("relax.max_total");
        this.finalSmoothing = settings.integer("relax.final_smoothing");
    }

    /**
     * Run the relaxation.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Moves centerline points of MAIN and BRANCH channels.
     *
     * Raises:
     *     None
     */
    public void relax() {
        original = new Vec2[network.channels.size()][];

        for (Channel channel : network.channels) {
            original[channel.id] = channel.points.toArray(new Vec2[0]);
        }

        for (int round = 0; round < iterations; round++) {
            boolean moved = pushApart();

            smooth();
            reattachBranches();

            if (!moved) {
                break;
            }
        }

        for (int pass = 0; pass < finalSmoothing; pass++) {
            smooth();
            reattachBranches();
        }
    }

    /**
     * One pushing pass over all points.
     *
     * Args:
     *     None
     *
     * Returns:
     *     True when at least one point was too close and got pushed.
     *
     * Side effects:
     *     Moves points.
     *
     * Raises:
     *     None
     */
    private boolean pushApart() {
        PointIndex index = new PointIndex(8);
        double maxHalfWidth = network.shape.mainWidthStart() / 2.0;

        for (Channel channel : network.channels) {
            index.addChannel(channel);
        }

        boolean moved = false;

        for (Channel channel : network.channels) {
            int first = firstMovable(channel);
            int last = channel.size() - 1 - channel.mouthPoints;

            for (int point = first; point < last; point++) {
                double mobility = mobility(channel, point, first, last);

                if (mobility <= 0) {
                    continue;
                }

                Vec2 position = channel.points.get(point);
                double halfWidth = channel.width[point] / 2.0;
                double pushX = 0;
                double pushZ = 0;

                List<PointIndex.Entry> nearby = index.near(position, halfWidth + maxHalfWidth + gap);

                for (PointIndex.Entry entry : nearby) {
                    if (entry.channelId() == channel.id) {
                        continue;
                    }

                    Channel other = network.channel(entry.channelId());

                    if (network.nearJunction(channel, other, position, junctionRadius)) {
                        continue;
                    }

                    double needed = halfWidth + entry.halfWidth() + gap;
                    double distance = position.distance(entry.point());

                    if (distance >= needed) {
                        continue;
                    }

                    Vec2 away = position.sub(entry.point()).normalized();
                    double amount = (needed - distance) * 0.5;

                    pushX += away.x() * amount;
                    pushZ += away.z() * amount;
                }

                if (pushX != 0 || pushZ != 0) {
                    Vec2 push = sidewaysOnly(channel, point, new Vec2(pushX, pushZ));
                    double length = Math.min(maxStep, push.length()) * mobility;
                    Vec2 step = push.normalized().scale(length);

                    Vec2 target = position.add(step);
                    Vec2 home = original[channel.id][point];
                    Vec2 offset = target.sub(home);

                    if (offset.length() > maxTotal) {
                        target = home.add(offset.normalized().scale(maxTotal));
                    }

                    channel.points.set(point, target);
                    moved = true;
                }
            }
        }

        return moved;
    }

    /**
     * Keep only the part of a push that is across the channel, so points do not slide
     * along their own line (which would bunch them into beads).
     *
     * Args:
     *     channel
     *         The channel being pushed.
     *     point
     *         Point index.
     *     push
     *         The raw push vector.
     *
     * Returns:
     *     The push projected onto the channel's sideways direction.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static Vec2 sidewaysOnly(
            Channel channel,
            int point,
            Vec2 push
    ) {
        Vec2 side = channel.tangent(point).perpendicular();
        double amount = push.x() * side.x() + push.z() * side.z();

        return side.scale(amount);
    }

    /**
     * Smooth movable points with one averaging pass.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Moves points slightly.
     *
     * Raises:
     *     None
     */
    private void smooth() {
        for (Channel channel : network.channels) {
            int first = firstMovable(channel);
            int last = channel.size() - 1 - channel.mouthPoints;
            Vec2[] copy = channel.points.toArray(new Vec2[0]);

            for (int point = Math.max(1, first); point < last; point++) {
                double mobility = mobility(channel, point, first, last);
                Vec2 average = copy[point - 1].add(copy[point + 1]).scale(0.5);
                Vec2 smoothed = Vec2.lerp(copy[point], average, 0.5 * mobility);

                channel.points.set(point, smoothed);
            }
        }
    }

    /**
     * Move each branch start back onto its parent's fork point, blending the first stretch.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Moves the first points of branches; updates fork records.
     *
     * Raises:
     *     None
     */
    private void reattachBranches() {
        for (Channel channel : network.channels) {
            if (channel.parentId < 0) {
                continue;
            }

            Vec2 fork = network.channel(channel.parentId).points.get(channel.parentIndex);
            Vec2 shift = fork.sub(channel.start());
            int blend = (int) Math.min(anchorLength, channel.size() - 1);

            for (int point = 0; point < blend; point++) {
                double weight = 1.0 - point / (double) blend;

                channel.points.set(point, channel.points.get(point).add(shift.scale(weight)));
            }
        }

        for (int forkIndex = 0; forkIndex < network.forks.size(); forkIndex++) {
            ChannelNetwork.Fork fork = network.forks.get(forkIndex);
            Vec2 point = network.channel(fork.parentId()).points.get(fork.parentIndex());

            network.forks.set(forkIndex, new ChannelNetwork.Fork(point, fork.parentId(), fork.childId(), fork.parentIndex()));
        }
    }

    /**
     * First point of a channel that may move.
     *
     * Args:
     *     channel
     *         The channel.
     *
     * Returns:
     *     Point index (the river upstream of the apex never moves).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static int firstMovable(
            Channel channel
    ) {
        return channel.kind == Channel.Kind.MAIN ? channel.deltaStartIndex + 1 : 1;
    }

    /**
     * How freely a point may move: 0 near fixed ends, 1 in the middle.
     *
     * Args:
     *     channel
     *         The channel.
     *     point
     *         Point index.
     *     first
     *         First movable index.
     *     last
     *         Index of the fixed outlet point.
     *
     * Returns:
     *     Mobility between 0 and 1.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private double mobility(
            Channel channel,
            int point,
            int first,
            int last
    ) {
        double fromStart = point - first;
        double toEnd = last - point;

        double rise = CurveBuilder.smoothstep(0, anchorLength, fromStart);
        double fall = CurveBuilder.smoothstep(0, anchorLength, toEnd);

        return rise * fall;
    }
}

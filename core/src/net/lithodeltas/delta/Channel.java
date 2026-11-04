package net.lithodeltas.delta;

import java.util.ArrayList;
import java.util.List;

/**
 * One water channel: a centerline sampled about every block, with a width and depth per point.
 *
 * Points run downstream (from the fork or river toward the sea or the receiving channel).
 */
public final class Channel {

    /** The role of a channel in the network. */
    public enum Kind {
        /** Upstream river plus the main shaft through the delta. */
        MAIN,
        /** A distributary branch that reaches the sea. */
        BRANCH,
        /** A short connector that rejoins a neighbouring channel. */
        REJOIN,
        /** A small dead-end marsh creek. */
        CREEK
    }

    public final int id;
    public final Kind kind;
    public final int parentId;
    public final int parentIndex;
    public final int generation;

    public final List<Vec2> points = new ArrayList<>();
    public double[] width = new double[0];
    public double[] depth = new double[0];

    /** True when this channel ends in the sea (an outlet). */
    public boolean outlet;

    /** For REJOIN channels: the receiving channel and the point index where it joins. */
    public int receiverId = -1;
    public int receiverIndex = -1;

    /** Index of the point where the channel crosses the apex (MAIN only), else 0. */
    public int deltaStartIndex;

    /** Number of points at the end that form the river mouth extension (outlets only). */
    public int mouthPoints;

    /**
     * Create an empty channel.
     *
     * Args:
     *     id
     *         Unique channel id within the network.
     *     kind
     *         Role of the channel.
     *     parentId
     *         Id of the channel it forks from, or -1 for the main channel.
     *     parentIndex
     *         Point index on the parent where it forks, or -1.
     *     generation
     *         0 for main, 1 for branches leaving the main shaft, 2 for branches of those, and so on.
     *
     * Returns:
     *     A new channel without points.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Channel(
            int id,
            Kind kind,
            int parentId,
            int parentIndex,
            int generation
    ) {
        this.id = id;
        this.kind = kind;
        this.parentId = parentId;
        this.parentIndex = parentIndex;
        this.generation = generation;
    }

    /**
     * Number of centerline points.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The point count.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public int size() {
        return points.size();
    }

    /**
     * Point index at a fraction of the channel length (points are about one block apart).
     *
     * Args:
     *     fraction
     *         0 is the start, 1 is the end.
     *     fromIndex
     *         Index where the measured stretch starts (for MAIN, the apex).
     *
     * Returns:
     *     The nearest point index.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public int indexAt(
            double fraction,
            int fromIndex
    ) {
        int span = size() - 1 - fromIndex;
        int index = fromIndex + (int) Math.round(span * fraction);

        return Math.max(fromIndex, Math.min(size() - 1, index));
    }

    /**
     * Downstream direction at a point.
     *
     * Args:
     *     index
     *         Point index.
     *
     * Returns:
     *     Unit tangent vector.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Vec2 tangent(
            int index
    ) {
        int before = Math.max(0, index - 3);
        int after = Math.min(size() - 1, index + 3);

        Vec2 direction = points.get(after).sub(points.get(before));

        return direction.normalized();
    }

    /**
     * First point.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The start of the centerline.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Vec2 start() {
        return points.get(0);
    }

    /**
     * Last point.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The end of the centerline.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Vec2 end() {
        return points.get(size() - 1);
    }
}

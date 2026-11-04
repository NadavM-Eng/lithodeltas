package net.lithodeltas.delta;

import java.util.ArrayList;
import java.util.List;

/**
 * The planned channel network of one delta: channels, forks, outlets and planning notes.
 */
public final class ChannelNetwork {

    /** A point where one channel splits off another. */
    public record Fork(
            Vec2 point,
            int parentId,
            int childId,
            int parentIndex
    ) {
    }

    public final DeltaShape shape;
    /** First split point. Starts in the planner's local frame; turned to the world frame at the end. */
    public Vec2 apex;
    public final List<Channel> channels = new ArrayList<>();
    public final List<Fork> forks = new ArrayList<>();
    public final List<String> notes = new ArrayList<>();

    /**
     * Create an empty network.
     *
     * Args:
     *     shape
     *         The per-delta random choices.
     *     apex
     *         The first split point (start of the delta).
     *
     * Returns:
     *     A new network without channels.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public ChannelNetwork(
            DeltaShape shape,
            Vec2 apex
    ) {
        this.shape = shape;
        this.apex = apex;
    }

    /**
     * Look up a channel by id.
     *
     * Args:
     *     id
     *         Channel id.
     *
     * Returns:
     *     The channel.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IndexOutOfBoundsException
     *         When no channel has that id.
     */
    public Channel channel(
            int id
    ) {
        return channels.get(id);
    }

    /**
     * Whether a point is close to a junction that legitimately connects two channels
     * (a fork between them, two siblings leaving the same fork, or a rejoin).
     *
     * Args:
     *     a
     *         First channel.
     *     b
     *         Second channel.
     *     position
     *         Point (usually on channel a) being checked.
     *     radius
     *         Junction radius in blocks; the main channel's start width is added to it.
     *
     * Returns:
     *     True when a and b meet near this point, so closeness there is expected.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public boolean nearJunction(
            Channel a,
            Channel b,
            Vec2 position,
            double radius
    ) {
        double reach = radius + shape.mainWidthStart();

        for (Fork fork : forks) {
            boolean links = (fork.parentId() == a.id && fork.childId() == b.id)
                    || (fork.parentId() == b.id && fork.childId() == a.id);

            boolean siblings = a.parentId >= 0
                    && a.parentId == b.parentId
                    && fork.parentId() == a.parentId
                    && Math.abs(a.parentIndex - b.parentIndex) < reach;

            if ((links || siblings) && fork.point().distance(position) < reach) {
                return true;
            }
        }

        for (Channel connector : new Channel[] {a, b}) {
            if (connector.kind != Channel.Kind.REJOIN) {
                continue;
            }

            Channel other = connector == a ? b : a;

            if (connector.receiverId == other.id && connector.end().distance(position) < reach) {
                return true;
            }
        }

        return false;
    }

    /**
     * Count channels that reach the sea.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Number of outlet channels.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public int outletCount() {
        int count = 0;

        for (Channel channel : channels) {
            if (channel.outlet) {
                count++;
            }
        }

        return count;
    }

    /**
     * Count channels of one kind.
     *
     * Args:
     *     kind
     *         Channel kind to count.
     *
     * Returns:
     *     Number of channels of that kind.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public int count(
            Channel.Kind kind
    ) {
        int count = 0;

        for (Channel channel : channels) {
            if (channel.kind == kind) {
                count++;
            }
        }

        return count;
    }
}

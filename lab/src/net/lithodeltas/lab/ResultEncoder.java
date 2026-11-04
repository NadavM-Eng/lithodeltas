package net.lithodeltas.lab;

import java.util.ArrayList;
import java.util.List;

import net.lithodeltas.delta.Channel;
import net.lithodeltas.delta.ChannelNetwork;
import net.lithodeltas.delta.DeltaGenerator;
import net.lithodeltas.delta.TerrainMap;
import net.lithodeltas.delta.Vec2;

/**
 * Converts a generated delta into the JSON the browser viewer draws.
 *
 * The block map is sent as base64 byte arrays (one byte per block) to keep it small.
 * Heights are stored as height + 64 so they fit in an unsigned byte.
 */
public final class ResultEncoder {

    /**
     * Not instantiable.
     *
     * Args:
     *     None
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
    private ResultEncoder() {
    }

    /**
     * Encode one result.
     *
     * Args:
     *     result
     *         Generator output.
     *     pointStep
     *         Send every n-th centerline point (1 = all).
     *
     * Returns:
     *     JSON text.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public static String encode(
            DeltaGenerator.Result result,
            int pointStep
    ) {
        TerrainMap map = result.map();
        ChannelNetwork network = result.network();

        Json json = new Json().raw("{");

        json.key("seed").value(result.seed()).raw(",");
        json.key("attempt").value(result.attempt() + 1).raw(",");
        json.key("passed").value(result.report().passed()).raw(",");
        json.key("failures").value(result.report().failures).raw(",");
        json.key("notes").value(network.notes).raw(",");
        json.key("metrics").value(result.report().metrics).raw(",");
        json.key("ms").value(result.millis()).raw(",");
        json.key("apex").value(List.of(network.apex.x(), network.apex.z())).raw(",");

        encodeMap(json, map);
        json.raw(",");
        encodeChannels(json, network, pointStep);
        json.raw(",");
        encodeForks(json, network);

        return json.raw("}").toString();
    }

    /**
     * Write the block map arrays.
     *
     * Args:
     *     json
     *         Builder to write into.
     *     map
     *         The block map.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Appends to the builder.
     *
     * Raises:
     *     None
     */
    private static void encodeMap(
            Json json,
            TerrainMap map
    ) {
        int cells = map.width * map.depth;
        byte[] heights = new byte[cells];

        for (int index = 0; index < cells; index++) {
            heights[index] = (byte) (map.height[index] + 64);
        }

        json.key("map").raw("{");
        json.key("minX").value(map.minX).raw(",");
        json.key("minZ").value(map.minZ).raw(",");
        json.key("width").value(map.width).raw(",");
        json.key("depth").value(map.depth).raw(",");
        json.key("surface").base64(map.surface).raw(",");
        json.key("height").base64(heights).raw(",");
        json.key("region").base64(map.region).raw(",");
        json.key("veg").base64(map.vegetation);
        json.raw("}");
    }

    /**
     * Write channel centerlines with width and depth.
     *
     * Args:
     *     json
     *         Builder to write into.
     *     network
     *         The channel network.
     *     pointStep
     *         Send every n-th point.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Appends to the builder.
     *
     * Raises:
     *     None
     */
    private static void encodeChannels(
            Json json,
            ChannelNetwork network,
            int pointStep
    ) {
        json.key("channels").raw("[");

        for (int index = 0; index < network.channels.size(); index++) {
            Channel channel = network.channels.get(index);
            List<Double> points = new ArrayList<>();

            for (int point = 0; point < channel.size(); point += pointStep) {
                addPoint(points, channel, point);
            }

            if ((channel.size() - 1) % pointStep != 0) {
                addPoint(points, channel, channel.size() - 1);
            }

            if (index > 0) {
                json.raw(",");
            }

            json.raw("{");
            json.key("id").value(channel.id).raw(",");
            json.key("kind").value(channel.kind.name()).raw(",");
            json.key("gen").value(channel.generation).raw(",");
            json.key("parent").value(channel.parentId).raw(",");
            json.key("outlet").value(channel.outlet).raw(",");
            json.key("deltaStart").value(channel.deltaStartIndex / pointStep).raw(",");
            json.key("pts").value(points);
            json.raw("}");
        }

        json.raw("]");
    }

    /**
     * Add one point as x, z, width, depth (rounded to 0.1).
     *
     * Args:
     *     points
     *         Flat list to append to.
     *     channel
     *         The channel.
     *     point
     *         Point index.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Appends four numbers to the list.
     *
     * Raises:
     *     None
     */
    private static void addPoint(
            List<Double> points,
            Channel channel,
            int point
    ) {
        Vec2 position = channel.points.get(point);

        points.add(round(position.x()));
        points.add(round(position.z()));
        points.add(round(channel.width[point]));
        points.add(round(channel.depth[point]));
    }

    /**
     * Write fork points.
     *
     * Args:
     *     json
     *         Builder to write into.
     *     network
     *         The channel network.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Appends to the builder.
     *
     * Raises:
     *     None
     */
    private static void encodeForks(
            Json json,
            ChannelNetwork network
    ) {
        List<List<Object>> forks = new ArrayList<>();

        for (ChannelNetwork.Fork fork : network.forks) {
            String kind = network.channel(fork.childId()).kind.name();

            forks.add(List.of(round(fork.point().x()), round(fork.point().z()), kind));
        }

        json.key("forks").value(forks);
    }

    /**
     * Round to one decimal.
     *
     * Args:
     *     value
     *         Input value.
     *
     * Returns:
     *     The rounded value.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static double round(
            double value
    ) {
        return Math.round(value * 10) / 10.0;
    }
}

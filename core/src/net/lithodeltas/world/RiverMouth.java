package net.lithodeltas.world;

import java.util.List;

import net.lithodeltas.delta.Vec2;

/**
 * One place where a river reaches the sea.
 *
 * Args:
 *     position
 *         Block position where the river's center line crosses the coast.
 *     riverDirection
 *         Unit vector the river flows in at the mouth (toward the sea).
 *     seaDirection
 *         Unit vector pointing from the coast out to open sea.
 *     width
 *         Estimated river width in blocks just upstream of the mouth.
 *     centerLine
 *         The river's center line from the mouth going upstream, one point every
 *         mouths.trace_step blocks.
 */
public record RiverMouth(
        Vec2 position,
        Vec2 riverDirection,
        Vec2 seaDirection,
        double width,
        List<Vec2> centerLine,
        Vec2 coast
) {
}

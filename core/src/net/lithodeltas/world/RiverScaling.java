package net.lithodeltas.world;

import java.util.HashMap;
import java.util.Map;

import net.lithodeltas.delta.DeltaSettings;

/**
 * Lab settings scaled to a river's width: the whole delta grows with the river.
 * Used by the world (planning each real delta) and by the Mod Menu preview, so the preview
 * shows exactly what the game would plan for a river of that width. No Minecraft code.
 * (Moved unchanged from DeltaWorld.scaledToRiver in 0.14.0.)
 */
public final class RiverScaling {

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
    private RiverScaling() {
    }

    /**
     * Lab settings scaled to a river's width.
     *
     * Args:
     *     lab
     *         The lab (delta shape) settings.
     *     world
     *         The world settings.
     *     riverWidth
     *         Measured river width in blocks.
     *
     * Returns:
     *     Lab settings with size and channel widths multiplied, and the lab's random river
     *     arrival angle replaced (the real river sets the direction).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When a needed setting is missing.
     */
    public static DeltaSettings scaledToRiver(
            DeltaSettings lab,
            DeltaSettings world,
            double riverWidth
    ) {
        double factor = riverWidth / world.num("world.reference_river_width");
        factor = Math.max(world.num("world.river_scale_min"), Math.min(world.num("world.river_scale_max"), factor));
        Map<String, String> overrides = new HashMap<>();
        String[] keys = {
                "delta.size_multiplier",
                "channel.main.width_start",
                "channel.main.width_end",
                "channel.branch.width_start",
                "channel.branch.width_end"
        };

        for (String key : keys) {
            overrides.put(key, Double.toString(lab.num(key) * factor));
        }

        overrides.put("delta.river_angle_max_degrees", world.text("world.river_angle_max_degrees"));

        if (world.flag("world.main_channel_from_river")) {
            double start = lab.num("channel.main.width_start");
            double end = lab.num("channel.main.width_end");
            overrides.put("channel.main.width_start", Double.toString(riverWidth));
            overrides.put("channel.main.width_end", Double.toString(riverWidth * end / start
                    * world.num("world.main_channel_end_ratio")));
        }

        // The first split starts a multiple of the river's width before the coast (the lab
        // multiplies its inland range by the size multiplier, so divide that back out).
        double size = lab.num("delta.size_multiplier") * factor;
        double inlandMin = world.num("world.inland_min_widths") * riverWidth / size;
        double inlandMax = world.num("world.inland_max_widths") * riverWidth / size;
        double extra = Math.max(0, inlandMax - lab.num("delta.inland.max"));

        overrides.put("delta.inland.min", Double.toString(inlandMin));
        overrides.put("delta.inland.max", Double.toString(inlandMax));
        overrides.put("delta.total.min", Double.toString(lab.num("delta.total.min") + extra / 2));
        overrides.put("delta.total.max", Double.toString(lab.num("delta.total.max") + extra));
        overrides.put("veg.tree_chance_delta", world.text("world.tree_chance"));

        overrides.put("veg.tree_chance_delta",
                Double.toString(lab.num("veg.tree_chance_delta") * world.num("world.tree_density")));

        for (String key : world.text("world.lush_keys").split(",")) {
            String trimmed = key.trim();
            overrides.put(trimmed, Double.toString(lab.num(trimmed) * world.num("world.lushness")));
        }

        return lab.withOverrides(overrides);
    }
}

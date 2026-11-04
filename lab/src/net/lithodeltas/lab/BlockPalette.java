package net.lithodeltas.lab;

import java.util.LinkedHashMap;
import java.util.Map;

import net.lithodeltas.delta.DeltaSettings;

/**
 * Which Minecraft blocks the exporter uses, read from a palette .properties file.
 *
 * Block values look like "minecraft:oak_leaves[persistent=true,distance=7]".
 * Numbers (chances, heights) come from the same file, so nothing is hardcoded.
 */
public final class BlockPalette {

    /** One block state: id plus properties. */
    public record State(
            String name,
            Map<String, String> properties
    ) {

        /**
         * Parse "namespace:id[key=value,...]".
         *
         * Args:
         *     text
         *         Block state text.
         *
         * Returns:
         *     The parsed state.
         *
         * Side effects:
         *     None
         *
         * Raises:
         *     IllegalArgumentException
         *         When the text is empty.
         */
        public static State parse(
                String text
        ) {
            String trimmed = text.trim();

            if (trimmed.isEmpty()) {
                throw new IllegalArgumentException("Empty block state");
            }

            int open = trimmed.indexOf('[');
            Map<String, String> properties = new LinkedHashMap<>();

            if (open < 0) {
                return new State(trimmed, properties);
            }

            String name = trimmed.substring(0, open);
            String inside = trimmed.substring(open + 1, trimmed.lastIndexOf(']'));

            for (String pair : inside.split(",")) {
                String[] parts = pair.split("=", 2);

                if (parts.length == 2) {
                    properties.put(parts[0].trim(), parts[1].trim());
                }
            }

            return new State(name, properties);
        }
    }

    private final DeltaSettings values;

    /**
     * Wrap palette settings.
     *
     * Args:
     *     values
     *         Settings loaded from the palette file.
     *
     * Returns:
     *     A new palette.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public BlockPalette(
            DeltaSettings values
    ) {
        this.values = values;
    }

    /**
     * A block by key.
     *
     * Args:
     *     key
     *         Palette key, for example "block.grass".
     *
     * Returns:
     *     The block state.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When the key is missing.
     */
    public State block(
            String key
    ) {
        return State.parse(values.text(key));
    }

    /**
     * One block from a list, chosen at random.
     *
     * The value is a list separated by '|', for example
     * "minecraft:poppy | minecraft:dandelion | minecraft:cornflower".
     *
     * Args:
     *     key
     *         Palette key.
     *     roll
     *         Random value in [0, 1).
     *
     * Returns:
     *     The chosen block state.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When the key is missing.
     */
    public State pick(
            String key,
            double roll
    ) {
        String[] options = values.text(key).split("\\|");
        int choice = Math.min(options.length - 1, (int) Math.floor(roll * options.length));

        return State.parse(options[choice]);
    }

    /**
     * A number by key.
     *
     * Args:
     *     key
     *         Palette key, for example "chance.short_grass".
     *
     * Returns:
     *     The value.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When the key is missing.
     */
    public double num(
            String key
    ) {
        return values.num(key);
    }
}

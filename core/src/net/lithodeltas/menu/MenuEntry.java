package net.lithodeltas.menu;

import java.util.List;

/**
 * One setting on the settings screen (one menu.<nn> line of menu.properties).
 *
 * Args:
 *     id
 *         The line's number (menu.<nn>), unique.
 *     tab
 *         Tab name.
 *     group
 *         Group name inside the tab.
 *     file
 *         world or lab.
 *     key
 *         Settings key.
 *     type
 *         double, int or choice:a/b/c.
 *     min
 *         Smallest value (numbers).
 *     max
 *         Largest value (numbers).
 *     label
 *         Shown name.
 *     description
 *         Shown help.
 *     searchWords
 *         Extra words the search also matches.
 */
public record MenuEntry(
        String id,
        String tab,
        String group,
        String file,
        String key,
        String type,
        double min,
        double max,
        String label,
        String description,
        List<String> searchWords
) {

    /**
     * Whether the setting is a choice between named options.
     *
     * Args:
     *     None
     *
     * Returns:
     *     True for choice:a/b/c types.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public boolean isChoice() {
        return type.startsWith("choice:");
    }

    /**
     * Whether the setting is a whole number.
     *
     * Args:
     *     None
     *
     * Returns:
     *     True for int.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public boolean isInt() {
        return type.equals("int");
    }

    /**
     * The options of a choice setting.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The options in order (empty for numbers).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public List<String> options() {
        if (!isChoice()) {
            return List.of();
        }

        return List.of(type.substring("choice:".length()).split("/"));
    }
}

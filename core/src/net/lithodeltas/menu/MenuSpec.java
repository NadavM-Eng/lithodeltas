package net.lithodeltas.menu;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import net.lithodeltas.delta.DeltaSettings;

/**
 * The settings screen's list of settings, read from menu.properties:
 *     menu.<nn> = tab | group | file | key | type | min | max | label | description | search words
 * Lines are shown in the order of their number.
 */
public final class MenuSpec {

    private static final int PARTS = 10;

    private final List<MenuEntry> entries;

    /**
     * Wrap a parsed list.
     *
     * Args:
     *     entries
     *         The settings, in order.
     *
     * Returns:
     *     A new spec.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private MenuSpec(
            List<MenuEntry> entries
    ) {
        this.entries = List.copyOf(entries);
    }

    /**
     * Read the settings list from menu.properties.
     *
     * Args:
     *     menu
     *         The menu.properties settings.
     *
     * Returns:
     *     The spec.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When a line does not have 10 parts or a number is malformed.
     */
    public static MenuSpec parse(
            DeltaSettings menu
    ) {
        List<MenuEntry> list = new ArrayList<>();
        Map<String, String> sorted = new TreeMap<>(menu.asMap());

        for (Map.Entry<String, String> line : sorted.entrySet()) {
            if (line.getKey().matches("menu\\.\\d+")) {
                list.add(entry(line.getKey(), line.getValue()));
            }
        }

        return new MenuSpec(list);
    }

    /**
     * Parse one menu line.
     *
     * Args:
     *     id
     *         The line's key (menu.<nn>).
     *     value
     *         The line's value.
     *
     * Returns:
     *     The entry.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When the line is malformed.
     */
    private static MenuEntry entry(
            String id,
            String value
    ) {
        String[] parts = value.split("\\|", -1);

        if (parts.length != PARTS) {
            throw new IllegalArgumentException(id + " needs " + PARTS + " parts: " + value);
        }

        List<String> words = Arrays.stream(parts[9].split(","))
                .map(String::trim)
                .filter(word -> !word.isEmpty())
                .toList();

        return new MenuEntry(
                id,
                parts[0].trim(),
                parts[1].trim(),
                parts[2].trim(),
                parts[3].trim(),
                parts[4].trim(),
                Double.parseDouble(parts[5].trim()),
                Double.parseDouble(parts[6].trim()),
                parts[7].trim(),
                parts[8].trim(),
                words);
    }

    /**
     * All settings, in order.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The entries.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public List<MenuEntry> entries() {
        return entries;
    }

    /**
     * The tab names, in order of first appearance.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Tab names.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public List<String> tabs() {
        Set<String> tabs = new LinkedHashSet<>();

        for (MenuEntry entry : entries) {
            tabs.add(entry.tab());
        }

        return List.copyOf(tabs);
    }

    /**
     * The settings of one tab, in order.
     *
     * Args:
     *     tab
     *         Tab name.
     *
     * Returns:
     *     Its entries.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public List<MenuEntry> inTab(
            String tab
    ) {
        return entries.stream().filter(entry -> entry.tab().equals(tab)).toList();
    }

    /**
     * The setting with a key in a file.
     *
     * Args:
     *     file
     *         world or lab.
     *     key
     *         Settings key.
     *
     * Returns:
     *     The entry, or null when the screen does not show it.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public MenuEntry find(
            String file,
            String key
    ) {
        for (MenuEntry entry : entries) {
            if (entry.file().equals(file) && entry.key().equals(key)) {
                return entry;
            }
        }

        return null;
    }
}

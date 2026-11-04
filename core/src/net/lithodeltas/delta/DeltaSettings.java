package net.lithodeltas.delta;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

/**
 * All tunable numbers of the delta generator, read from a .properties file.
 *
 * No design number is written inside the algorithm code. Every value comes from here,
 * so the lab sliders, the config file and (later) the Mod Menu all drive the same keys.
 */
public final class DeltaSettings {

    private final Map<String, String> values;

    /**
     * Wrap a key/value map.
     *
     * Args:
     *     values
     *         Setting keys mapped to their text values.
     *
     * Returns:
     *     A new settings object (copies the map).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public DeltaSettings(
            Map<String, String> values
    ) {
        this.values = new TreeMap<>(values);
    }

    /**
     * Load settings from a .properties file.
     *
     * Args:
     *     file
     *         Path of the properties file.
     *
     * Returns:
     *     The loaded settings.
     *
     * Side effects:
     *     Reads the file.
     *
     * Raises:
     *     IOException
     *         When the file cannot be read.
     */
    public static DeltaSettings load(
            Path file
    ) throws IOException {
        try (InputStream input = Files.newInputStream(file)) {
            return load(input);
        }
    }

    /**
     * Load settings from a stream in .properties format.
     *
     * Args:
     *     input
     *         The stream to read (UTF-8).
     *
     * Returns:
     *     The loaded settings.
     *
     * Side effects:
     *     Reads the stream.
     *
     * Raises:
     *     IOException
     *         When the stream cannot be read.
     */
    public static DeltaSettings load(
            InputStream input
    ) throws IOException {
        Properties properties = new Properties();

        properties.load(new InputStreamReader(input, StandardCharsets.UTF_8));

        Map<String, String> map = new TreeMap<>();

        for (String key : properties.stringPropertyNames()) {
            map.put(key, properties.getProperty(key).trim());
        }

        return new DeltaSettings(map);
    }

    /**
     * Copy with some values replaced (used for lab sliders).
     *
     * Args:
     *     overrides
     *         Keys and new values. Unknown keys are ignored so a typo cannot add settings.
     *
     * Returns:
     *     A new settings object.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public DeltaSettings withOverrides(
            Map<String, String> overrides
    ) {
        Map<String, String> merged = new TreeMap<>(values);

        for (Map.Entry<String, String> entry : overrides.entrySet()) {
            if (merged.containsKey(entry.getKey())) {
                merged.put(entry.getKey(), entry.getValue());
            }
        }

        return new DeltaSettings(merged);
    }

    /**
     * Read a number.
     *
     * Args:
     *     key
     *         Setting key.
     *
     * Returns:
     *     The value as a double.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When the key is missing or not a number.
     */
    public double num(
            String key
    ) {
        String text = require(key);

        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException error) {
            throw new IllegalArgumentException("Setting " + key + " is not a number: " + text);
        }
    }

    /**
     * Read a whole number.
     *
     * Args:
     *     key
     *         Setting key.
     *
     * Returns:
     *     The value rounded to an int.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When the key is missing or not a number.
     */
    public int integer(
            String key
    ) {
        return (int) Math.round(num(key));
    }

    /**
     * Read a true/false value.
     *
     * Args:
     *     key
     *         Setting key.
     *
     * Returns:
     *     True when the value is "true", "1" or "yes".
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When the key is missing.
     */
    public boolean flag(
            String key
    ) {
        String text = require(key).toLowerCase();

        return text.equals("true") || text.equals("1") || text.equals("yes");
    }

    /**
     * Read a text value.
     *
     * Args:
     *     key
     *         Setting key.
     *
     * Returns:
     *     The raw text.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When the key is missing.
     */
    public String text(
            String key
    ) {
        return require(key);
    }

    /**
     * Whether a setting exists.
     *
     * Args:
     *     key
     *         Setting key.
     *
     * Returns:
     *     True if set.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public boolean has(
            String key
    ) {
        return values.containsKey(key);
    }

    /**
     * All settings as a sorted copy.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The copy.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Map<String, String> asMap() {
        return new TreeMap<>(values);
    }

    /**
     * Fetch a value that must exist.
     *
     * Args:
     *     key
     *         Setting key.
     *
     * Returns:
     *     The text value.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When the key is missing.
     */
    private String require(
            String key
    ) {
        String text = values.get(key);

        if (text == null) {
            throw new IllegalArgumentException("Missing setting: " + key);
        }

        return text;
    }
}

package net.lithodeltas.mod;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Writes changed values into a .properties settings file, keeping its comments, order and
 * every other line as they are.
 */
public final class SettingsFile {

    private SettingsFile() {
    }

    /**
     * Replace the values of some keys in a file (keys not in the file are added at the end).
     *
     * Args:
     *     file
     *         The settings file.
     *     values
     *         Key to new value.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Rewrites the file.
     *
     * Raises:
     *     IOException
     *         If the file cannot be read or written.
     */
    public static void update(
            Path file,
            Map<String, String> values
    ) throws IOException {
        List<String> lines = Files.exists(file)
                ? new ArrayList<>(Files.readAllLines(file, StandardCharsets.UTF_8)) : new ArrayList<>();
        Set<String> written = new HashSet<>();

        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index);
            String trimmed = line.trim();
            int equals = trimmed.indexOf('=');

            if (trimmed.startsWith("#") || equals < 0) {
                continue;
            }

            String key = trimmed.substring(0, equals).trim();

            if (values.containsKey(key)) {
                lines.set(index, key + " = " + values.get(key));
                written.add(key);
            }
        }

        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (!written.contains(entry.getKey())) {
                lines.add(entry.getKey() + " = " + entry.getValue());
            }
        }

        Files.write(file, lines, StandardCharsets.UTF_8);
    }
}

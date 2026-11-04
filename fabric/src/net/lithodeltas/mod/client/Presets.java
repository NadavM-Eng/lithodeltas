package net.lithodeltas.mod.client;

import java.io.IOException;
import java.io.InputStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import net.lithodeltas.delta.DeltaSettings;
import net.lithodeltas.mod.DeltaWorld;
import net.lithodeltas.mod.LithoDeltasMod;

/**
 * Settings presets for the Mod Menu screen: .properties files in config/lithodeltas/presets.
 * The bundled presets are copied there the first time; saved presets hold every setting on the
 * screen.
 */
final class Presets {

    private static final String[] BUNDLED = {
            "big-and-extensive", "inland-delta", "nadav-golden-mix", "small-and-complex"
    };

    private Presets() {
    }

    /**
     * The presets folder, with the bundled presets written into it the first time.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The folder.
     *
     * Side effects:
     *     May create the folder and files.
     *
     * Raises:
     *     None (failures are logged).
     */
    static Path folder() {
        Path folder = LithoDeltasMod.configFolder().resolve("presets");

        try {
            Files.createDirectories(folder);

            for (String name : BUNDLED) {
                Path file = folder.resolve(name + ".properties");

                if (Files.exists(file)) {
                    continue;
                }

                try (InputStream in = Presets.class.getResourceAsStream("/lithodeltas/defaults/presets/" + name + ".properties")) {
                    if (in != null) {
                        Files.copy(in, file);
                    }
                }
            }
        } catch (IOException failure) {
            System.err.println("[lithodeltas] cannot prepare presets: " + failure);
        }

        return folder;
    }

    /**
     * The names of all presets, sorted.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Preset names (file names without .properties).
     *
     * Side effects:
     *     May create the presets folder.
     *
     * Raises:
     *     None
     */
    static List<String> names() {
        List<String> names = new ArrayList<>();

        try (Stream<Path> files = Files.list(folder())) {
            files.map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".properties"))
                    .map(name -> name.substring(0, name.length() - ".properties".length()))
                    .sorted()
                    .forEach(names::add);
        } catch (IOException failure) {
            System.err.println("[lithodeltas] cannot list presets: " + failure);
        }

        return names;
    }

    /**
     * Whether a preset name can be used as a file name.
     *
     * Args:
     *     name
     *         The name.
     *
     * Returns:
     *     True for letters, digits, spaces, - and _ (1 to 40 characters).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    static boolean validName(
            String name
    ) {
        return name.trim().matches("[A-Za-z0-9 _-]{1,40}");
    }

    /**
     * The values a preset sets, sorted by settings file: keys on the screen go to their file;
     * other keys go to the lab file if it has them (Delta Lab presets), else are ignored.
     *
     * Args:
     *     name
     *         Preset name.
     *     entries
     *         The screen's settings.
     *     current
     *         Current settings (to know which other keys the lab file has).
     *
     * Returns:
     *     Per file (world, lab): key to value.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None (an unreadable preset sets nothing; logged).
     */
    static Map<String, Map<String, String>> load(
            String name,
            List<DeltaMenu.Entry> entries,
            DeltaWorld.Settings current
    ) {
        Map<String, Map<String, String>> values = empty();

        try {
            DeltaSettings preset = DeltaSettings.load(folder().resolve(name + ".properties"));

            for (Map.Entry<String, String> line : preset.asMap().entrySet()) {
                String file = fileOf(line.getKey(), entries);

                if (file == null && current.lab().asMap().containsKey(line.getKey())) {
                    file = "lab";
                }

                if (file != null) {
                    values.get(file).put(line.getKey(), line.getValue());
                }
            }
        } catch (IOException failure) {
            System.err.println("[lithodeltas] cannot read preset " + name + ": " + failure);
        }

        return values;
    }

    /**
     * Every setting on the screen at its bundled default (Reset all).
     *
     * Args:
     *     entries
     *         The screen's settings.
     *     world
     *         Bundled world defaults.
     *     lab
     *         Bundled lab defaults.
     *
     * Returns:
     *     Per file (world, lab): key to default value.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    static Map<String, Map<String, String>> defaults(
            List<DeltaMenu.Entry> entries,
            DeltaSettings world,
            DeltaSettings lab
    ) {
        Map<String, Map<String, String>> values = empty();

        for (DeltaMenu.Entry entry : entries) {
            DeltaSettings source = entry.file().equals("lab") ? lab : world;

            values.get(entry.file()).put(entry.key(), source.text(entry.key()));
        }

        return values;
    }

    /**
     * Save every setting on the screen, with its current value, as a preset.
     *
     * Args:
     *     name
     *         Preset name.
     *     entries
     *         The screen's settings.
     *     current
     *         Current settings.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes config/lithodeltas/presets/<name>.properties (replacing one of that name).
     *
     * Raises:
     *     None (failures are logged).
     */
    static void save(
            String name,
            List<DeltaMenu.Entry> entries,
            DeltaWorld.Settings current
    ) {
        Path file = folder().resolve(name.trim() + ".properties");

        try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            out.write("# River & Deltas preset \"" + name.trim() + "\", saved from the Mod Menu screen.\n");

            for (DeltaMenu.Entry entry : entries) {
                DeltaSettings source = entry.file().equals("lab") ? current.lab() : current.world();

                out.write("# " + entry.label() + "\n");
                out.write(entry.key() + " = " + source.text(entry.key()) + "\n");
            }
        } catch (IOException failure) {
            System.err.println("[lithodeltas] cannot save preset " + name + ": " + failure);
        }
    }

    private static String fileOf(
            String key,
            List<DeltaMenu.Entry> entries
    ) {
        for (DeltaMenu.Entry entry : entries) {
            if (entry.key().equals(key)) {
                return entry.file();
            }
        }

        return null;
    }

    private static Map<String, Map<String, String>> empty() {
        Map<String, Map<String, String>> values = new TreeMap<>();

        values.put("world", new TreeMap<>());
        values.put("lab", new TreeMap<>());

        return values;
    }
}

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
import java.util.stream.Stream;

import net.lithodeltas.delta.DeltaSettings;
import net.lithodeltas.menu.MenuEntry;
import net.lithodeltas.menu.MenuSpec;
import net.lithodeltas.mod.LithoDeltasMod;

/**
 * Settings presets for the settings screen: .properties files in config/lithodeltas/presets.
 * The bundled presets are copied there the first time; saved presets hold every setting on the
 * screen. Delta Lab presets may also hold other lab keys; the screen applies those too.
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
     * The values a preset sets, as written in its file (the screen's edit state decides which
     * of them it can use).
     *
     * Args:
     *     name
     *         Preset name.
     *
     * Returns:
     *     Key to value (empty when the preset cannot be read; logged).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    static Map<String, String> read(
            String name
    ) {
        try {
            return DeltaSettings.load(folder().resolve(name + ".properties")).asMap();
        } catch (IOException failure) {
            System.err.println("[lithodeltas] cannot read preset " + name + ": " + failure);

            return Map.of();
        }
    }

    /**
     * Save every setting on the screen, with its value on the screen, as a preset.
     *
     * Args:
     *     name
     *         Preset name.
     *     spec
     *         The screen's settings list (for the labels written as comments).
     *     values
     *         Key to value, in screen order.
     *
     * Returns:
     *     True when written.
     *
     * Side effects:
     *     Writes config/lithodeltas/presets/<name>.properties (replacing one of that name).
     *
     * Raises:
     *     None (failures are logged).
     */
    static boolean save(
            String name,
            MenuSpec spec,
            Map<String, String> values
    ) {
        Path file = folder().resolve(name.trim() + ".properties");

        try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            out.write("# River & Deltas preset \"" + name.trim() + "\", saved from the settings screen.\n");

            for (MenuEntry entry : spec.entries()) {
                out.write("# " + entry.label() + "\n");
                out.write(entry.key() + " = " + values.get(entry.key()) + "\n");
            }

            return true;
        } catch (IOException failure) {
            System.err.println("[lithodeltas] cannot save preset " + name + ": " + failure);

            return false;
        }
    }
}

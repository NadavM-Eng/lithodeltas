package net.lithodeltas.mod.client;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.lithodeltas.delta.DeltaSettings;
import net.lithodeltas.mod.DeltaWorld;
import net.lithodeltas.mod.LithoDeltasMod;
import net.lithodeltas.mod.SettingsFile;
import net.minecraft.network.chat.Component;

/**
 * The mod's settings screen in Mod Menu (Presets, River, Delta, Look and Search tabs), built
 * from the bundled menu.properties. The Presets tab can reset everything to the defaults,
 * load a preset, or save the current settings as a new preset. Saving writes the changed values into config/lithodeltas and
 * reloads the settings; they apply to land generated afterwards.
 */
public final class DeltaMenu implements ModMenuApi {

    /**
     * One setting on the screen.
     *
     * Args:
     *     section
     *         Tab name.
     *     file
     *         world or lab.
     *     key
     *         Settings key.
     *     type
     *         double, int or choice:a/b/c.
     *     min
     *         Smallest value.
     *     max
     *         Largest value.
     *     label
     *         Shown name.
     *     tooltip
     *         Shown help.
     */
    public record Entry(
            String section,
            String file,
            String key,
            String type,
            double min,
            double max,
            String label,
            String tooltip
    ) {
    }

    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        if (!FabricLoader.getInstance().isModLoaded("cloth-config")) {
            return parent -> null;
        }

        return DeltaMenu::build;
    }

    /**
     * Build the settings screen.
     *
     * Args:
     *     parent
     *         Screen to return to.
     *
     * Returns:
     *     The screen.
     *
     * Side effects:
     *     None (saving happens when the player presses Save).
     *
     * Raises:
     *     IllegalStateException
     *         If the bundled menu description is missing.
     */
    private static net.minecraft.client.gui.screens.Screen build(
            net.minecraft.client.gui.screens.Screen parent
    ) {
        DeltaSettings menu = loadMenu();
        DeltaWorld.Settings current = LithoDeltasMod.settings();
        Map<String, Map<String, String>> changes = new LinkedHashMap<>();
        ConfigBuilder builder = ConfigBuilder.create()
                .setParentScreen(parent)
                .setTitle(Component.literal(menu.text("menu.title")));
        ConfigEntryBuilder entries = builder.entryBuilder();
        Map<String, ConfigCategory> categories = new LinkedHashMap<>();

        changes.put("world", new TreeMap<>());
        changes.put("lab", new TreeMap<>());

        String keep = menu.text("menu.preset.keep");
        String reset = menu.text("menu.preset.reset");
        List<String> choices = new ArrayList<>(List.of(keep, reset));
        choices.addAll(Presets.names());
        String[] picked = {keep};
        String[] saveAs = {""};
        ConfigCategory presets = builder.getOrCreateCategory(Component.literal(menu.text("menu.preset.tab")));

        presets.addEntry(entries.startTextDescription(Component.literal(menu.text("menu.preset.description"))).build());
        presets.addEntry(entries.startSelector(Component.literal(menu.text("menu.preset.load")), choices.toArray(new String[0]), keep)
                .setDefaultValue(keep)
                .setTooltip(Component.literal(menu.text("menu.preset.load_tooltip")))
                .setSaveConsumer(value -> picked[0] = value)
                .build());
        presets.addEntry(entries.startStrField(Component.literal(menu.text("menu.preset.save")), "")
                .setDefaultValue("")
                .setTooltip(Component.literal(menu.text("menu.preset.save_tooltip")))
                .setErrorSupplier(value -> value.isBlank() || Presets.validName(value)
                        ? java.util.Optional.empty()
                        : java.util.Optional.of(Component.literal(menu.text("menu.preset.bad_name"))))
                .setSaveConsumer(value -> saveAs[0] = value.trim())
                .build());

        for (Entry entry : entries(menu)) {
            ConfigCategory category = categories.computeIfAbsent(entry.section(), name -> {
                ConfigCategory made = builder.getOrCreateCategory(Component.literal(name));
                String key = "menu.section." + name;

                if (menu.asMap().containsKey(key)) {
                    made.addEntry(entries.startTextDescription(Component.literal(menu.text(key))).build());
                }

                return made;
            });
            DeltaSettings file = entry.file().equals("lab") ? current.lab() : current.world();
            DeltaSettings defaults = defaults(entry.file());
            Map<String, String> fileChanges = changes.get(entry.file());
            Component label = Component.literal(entry.label());
            Component tooltip = Component.literal(entry.tooltip());

            if (entry.type().startsWith("choice:")) {
                String[] options = entry.type().substring("choice:".length()).split("/");

                category.addEntry(entries.startSelector(label, options, file.text(entry.key()))
                        .setDefaultValue(defaults.text(entry.key()))
                        .setTooltip(tooltip)
                        .setSaveConsumer(value -> fileChanges.put(entry.key(), value))
                        .build());
            } else if (entry.type().equals("int")) {
                category.addEntry(entries.startIntField(label, file.integer(entry.key()))
                        .setDefaultValue(defaults.integer(entry.key()))
                        .setMin((int) entry.min())
                        .setMax((int) entry.max())
                        .setTooltip(tooltip)
                        .setSaveConsumer(value -> fileChanges.put(entry.key(), Integer.toString(value)))
                        .build());
            } else {
                category.addEntry(entries.startDoubleField(label, file.num(entry.key()))
                        .setDefaultValue(defaults.num(entry.key()))
                        .setMin(entry.min())
                        .setMax(entry.max())
                        .setTooltip(tooltip)
                        .setSaveConsumer(value -> fileChanges.put(entry.key(), trim(value)))
                        .build());
            }
        }

        builder.setSavingRunnable(() -> {
            Map<String, Map<String, String>> values = changes;

            if (picked[0].equals(reset)) {
                values = Presets.defaults(entries(menu), defaults("world"), defaults("lab"));
            } else if (!picked[0].equals(keep)) {
                values = Presets.load(picked[0], entries(menu), current);
            }

            save(values);

            if (!saveAs[0].isEmpty()) {
                Presets.save(saveAs[0], entries(menu), LithoDeltasMod.settings());
            }

            picked[0] = keep;
            saveAs[0] = "";
        });

        return builder.build();
    }

    /**
     * Write the changed values and reload the settings.
     *
     * Args:
     *     changes
     *         Per file (world, lab): key to new value.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Rewrites config files; reloads settings.
     *
     * Raises:
     *     None (failures are logged).
     */
    private static void save(
            Map<String, Map<String, String>> changes
    ) {
        try {
            SettingsFile.update(LithoDeltasMod.configFolder().resolve("world.properties"), changes.get("world"));
            SettingsFile.update(LithoDeltasMod.configFolder().resolve("delta-lab.properties"), changes.get("lab"));
            LithoDeltasMod.reload();
        } catch (IOException failure) {
            System.err.println("[lithodeltas] cannot save settings: " + failure);
        }

        changes.values().forEach(map -> {
            try {
                map.clear();
            } catch (UnsupportedOperationException ignored) {
                // preset values are read-only copies
            }
        });
    }

    /**
     * The settings on the screen, in order.
     *
     * Args:
     *     menu
     *         The menu description.
     *
     * Returns:
     *     The entries.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         If a line is malformed.
     */
    public static List<Entry> entries(
            DeltaSettings menu
    ) {
        List<Entry> list = new ArrayList<>();
        Map<String, String> sorted = new TreeMap<>(menu.asMap());

        for (Map.Entry<String, String> line : sorted.entrySet()) {
            if (!line.getKey().matches("menu\\.\\d+")) {
                continue;
            }

            String[] parts = line.getValue().split("\\|", -1);

            if (parts.length != 8) {
                throw new IllegalArgumentException("menu line " + line.getKey() + " needs 8 parts: " + line.getValue());
            }

            list.add(new Entry(parts[0].trim(), parts[1].trim(), parts[2].trim(), parts[3].trim(),
                    Double.parseDouble(parts[4].trim()), Double.parseDouble(parts[5].trim()), parts[6].trim(),
                    parts[7].trim()));
        }

        return list;
    }

    /**
     * The bundled menu description.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The menu settings.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalStateException
     *         If it is missing.
     */
    private static DeltaSettings loadMenu() {
        return bundled("menu.properties");
    }

    /**
     * The bundled defaults of a settings file.
     *
     * Args:
     *     file
     *         world or lab.
     *
     * Returns:
     *     The defaults.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalStateException
     *         If they are missing.
     */
    static DeltaSettings defaults(
            String file
    ) {
        return bundled(file.equals("lab") ? "delta-lab.properties" : "world.properties");
    }

    private static DeltaSettings bundled(
            String name
    ) {
        try (InputStream in = DeltaMenu.class.getResourceAsStream("/lithodeltas/defaults/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing bundled " + name);
            }

            return DeltaSettings.load(in);
        } catch (IOException failure) {
            throw new IllegalStateException("cannot read bundled " + name, failure);
        }
    }

    /**
     * A number as short text (no trailing .0, rounded to 4 decimals).
     *
     * Args:
     *     value
     *         The number.
     *
     * Returns:
     *     The text.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    static String trim(
            double value
    ) {
        String text = java.math.BigDecimal.valueOf(Math.round(value * 10000) / 10000.0).stripTrailingZeros().toPlainString();

        return text;
    }
}

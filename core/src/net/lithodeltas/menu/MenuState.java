package net.lithodeltas.menu;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

import net.lithodeltas.delta.DeltaSettings;

/**
 * What the settings screen is editing: the working value of every setting on the screen,
 * starting from the saved settings. Nothing is written here; the screen saves changes().
 * Presets may also set lab keys that are not on the screen (Delta Lab presets); those are
 * kept as extra changes so the preview and Save include them.
 */
public final class MenuState {

    private static final String WORLD = "world";
    private static final String LAB = "lab";

    private final MenuSpec spec;
    private final Map<String, DeltaSettings> saved;
    private final Map<String, DeltaSettings> defaults;
    private final Map<String, Map<String, String>> working = new LinkedHashMap<>();
    private final Map<String, String> extraLab = new TreeMap<>();

    /**
     * Start editing from the saved settings.
     *
     * Args:
     *     spec
     *         The screen's settings list.
     *     savedWorld
     *         World settings as saved now.
     *     savedLab
     *         Lab settings as saved now.
     *     defaultWorld
     *         The mod's bundled world defaults.
     *     defaultLab
     *         The mod's bundled lab defaults.
     *
     * Returns:
     *     A new state.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When a setting on the screen is missing from the saved settings.
     */
    public MenuState(
            MenuSpec spec,
            DeltaSettings savedWorld,
            DeltaSettings savedLab,
            DeltaSettings defaultWorld,
            DeltaSettings defaultLab
    ) {
        this.spec = spec;
        this.saved = Map.of(WORLD, savedWorld, LAB, savedLab);
        this.defaults = Map.of(WORLD, defaultWorld, LAB, defaultLab);
        working.put(WORLD, new TreeMap<>());
        working.put(LAB, new TreeMap<>());

        for (MenuEntry entry : spec.entries()) {
            working.get(entry.file()).put(entry.key(), saved.get(entry.file()).text(entry.key()));
        }
    }

    /**
     * The screen's settings list.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The spec.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public MenuSpec spec() {
        return spec;
    }

    /**
     * The working value of a setting, as text.
     *
     * Args:
     *     entry
     *         The setting.
     *
     * Returns:
     *     Its value.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public String text(
            MenuEntry entry
    ) {
        return working.get(entry.file()).get(entry.key());
    }

    /**
     * The working value of a number setting.
     *
     * Args:
     *     entry
     *         The setting.
     *
     * Returns:
     *     Its value.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     NumberFormatException
     *         When the value is not a number.
     */
    public double number(
            MenuEntry entry
    ) {
        return Double.parseDouble(text(entry).trim());
    }

    /**
     * Set a number setting (kept within its range, whole numbers for int settings).
     *
     * Args:
     *     entry
     *         The setting.
     *     value
     *         New value.
     *
     * Returns:
     *     The value actually set.
     *
     * Side effects:
     *     Changes the working value.
     *
     * Raises:
     *     None
     */
    public double setNumber(
            MenuEntry entry,
            double value
    ) {
        double clamped = Math.max(entry.min(), Math.min(entry.max(), value));
        double kept = entry.isInt() ? Math.round(clamped) : clamped;

        working.get(entry.file()).put(entry.key(), format(kept, entry.isInt()));

        return kept;
    }

    /**
     * Set a choice setting.
     *
     * Args:
     *     entry
     *         The setting.
     *     option
     *         One of entry.options().
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Changes the working value.
     *
     * Raises:
     *     IllegalArgumentException
     *         When the option is not one of the setting's options.
     */
    public void setChoice(
            MenuEntry entry,
            String option
    ) {
        if (!entry.options().contains(option)) {
            throw new IllegalArgumentException(entry.key() + " has no option " + option);
        }

        working.get(entry.file()).put(entry.key(), option);
    }

    /**
     * Whether a setting differs from what is saved.
     *
     * Args:
     *     entry
     *         The setting.
     *
     * Returns:
     *     True when changed.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public boolean isChanged(
            MenuEntry entry
    ) {
        return !same(entry, text(entry), saved.get(entry.file()).text(entry.key()));
    }

    /**
     * Whether a setting is at the mod's default.
     *
     * Args:
     *     entry
     *         The setting.
     *
     * Returns:
     *     True when at the default.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public boolean isDefault(
            MenuEntry entry
    ) {
        return same(entry, text(entry), defaultText(entry));
    }

    /**
     * The mod's default value of a setting.
     *
     * Args:
     *     entry
     *         The setting.
     *
     * Returns:
     *     The default, as text.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public String defaultText(
            MenuEntry entry
    ) {
        return defaults.get(entry.file()).text(entry.key());
    }

    /**
     * Put one setting back to the mod's default.
     *
     * Args:
     *     entry
     *         The setting.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Changes the working value.
     *
     * Raises:
     *     None
     */
    public void resetToDefault(
            MenuEntry entry
    ) {
        working.get(entry.file()).put(entry.key(), defaultText(entry));
    }

    /**
     * Put every setting on the screen back to the mod's defaults (and drop extra preset keys).
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Changes every working value.
     *
     * Raises:
     *     None
     */
    public void resetAll() {
        for (MenuEntry entry : spec.entries()) {
            resetToDefault(entry);
        }

        extraLab.clear();
    }

    /**
     * Apply a preset's values: settings on the screen take the preset's value; other lab keys
     * the saved lab file knows are kept as extra changes; anything else is ignored.
     *
     * Args:
     *     preset
     *         Key to value, as read from a preset file.
     *
     * Returns:
     *     How many values were applied.
     *
     * Side effects:
     *     Changes working values.
     *
     * Raises:
     *     None
     */
    public int applyPreset(
            Map<String, String> preset
    ) {
        int applied = 0;

        for (Map.Entry<String, String> line : preset.entrySet()) {
            MenuEntry entry = findAnyFile(line.getKey());

            if (entry != null) {
                working.get(entry.file()).put(entry.key(), line.getValue().trim());
                applied++;
            } else if (saved.get(LAB).asMap().containsKey(line.getKey())) {
                extraLab.put(line.getKey(), line.getValue().trim());
                applied++;
            }
        }

        return applied;
    }

    /**
     * How many settings differ from what is saved (screen settings and extra preset keys).
     *
     * Args:
     *     None
     *
     * Returns:
     *     The count.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public int changeCount() {
        int count = 0;

        for (Map<String, String> file : changes().values()) {
            count += file.size();
        }

        return count;
    }

    /**
     * The values to write on Save: per file (world, lab), each key whose working value
     * differs from the saved one.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Per file: key to new value.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Map<String, Map<String, String>> changes() {
        Map<String, Map<String, String>> out = new TreeMap<>();
        out.put(WORLD, new TreeMap<>());
        out.put(LAB, new TreeMap<>());

        for (MenuEntry entry : spec.entries()) {
            if (isChanged(entry)) {
                out.get(entry.file()).put(entry.key(), text(entry));
            }
        }

        for (Map.Entry<String, String> extra : extraLab.entrySet()) {
            if (!extra.getValue().equals(saved.get(LAB).text(extra.getKey()))) {
                out.get(LAB).put(extra.getKey(), extra.getValue());
            }
        }

        return out;
    }

    /**
     * The settings as they would be after Save (for the preview).
     *
     * Args:
     *     file
     *         world or lab.
     *
     * Returns:
     *     Saved settings with the working values on top.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public DeltaSettings working(
            String file
    ) {
        return saved.get(file).withOverrides(changes().get(file));
    }

    /**
     * Every setting on the screen with its working value (for saving a preset).
     *
     * Args:
     *     None
     *
     * Returns:
     *     Key to value, in screen order.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Map<String, String> presetValues() {
        Map<String, String> values = new LinkedHashMap<>();

        for (MenuEntry entry : spec.entries()) {
            values.put(entry.key(), text(entry));
        }

        return values;
    }

    /**
     * A number as short text: whole numbers without decimals, others rounded to 4 decimals
     * without trailing zeros.
     *
     * Args:
     *     value
     *         The number.
     *     whole
     *         True for int settings.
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
    public static String format(
            double value,
            boolean whole
    ) {
        if (whole) {
            return Long.toString(Math.round(value));
        }

        double rounded = Math.round(value * 10000) / 10000.0;

        return BigDecimal.valueOf(rounded).stripTrailingZeros().toPlainString();
    }

    /**
     * Whether two values of a setting are the same (numbers compared as numbers).
     *
     * Args:
     *     entry
     *         The setting.
     *     a
     *         First value.
     *     b
     *         Second value.
     *
     * Returns:
     *     True when equal.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static boolean same(
            MenuEntry entry,
            String a,
            String b
    ) {
        if (entry.isChoice()) {
            return a.trim().equals(b.trim());
        }

        try {
            return Math.abs(Double.parseDouble(a.trim()) - Double.parseDouble(b.trim())) < 1e-9;
        } catch (NumberFormatException notNumbers) {
            return a.trim().equals(b.trim());
        }
    }

    /**
     * The setting with a key, in either file.
     *
     * Args:
     *     key
     *         Settings key.
     *
     * Returns:
     *     The entry, or null.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private MenuEntry findAnyFile(
            String key
    ) {
        MenuEntry world = spec.find(WORLD, key);

        return world != null ? world : spec.find(LAB, key);
    }
}

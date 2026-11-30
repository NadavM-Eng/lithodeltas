package net.lithodeltas.mod.client;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

import net.lithodeltas.delta.DeltaSettings;
import net.lithodeltas.mod.LithoDeltasMod;
import net.lithodeltas.mod.SettingsFile;

/**
 * Mod Menu entry point: opens the mod's own settings screen (DeltaScreen, since 0.14.0; Cloth
 * Config is no longer needed). Also holds the helpers the screen uses to read the bundled
 * files and to save.
 */
public final class DeltaMenu implements ModMenuApi {

    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return DeltaScreen::new;
    }

    /**
     * Write the changed values and reload the settings.
     *
     * Args:
     *     changes
     *         Per file (world, lab): key to new value.
     *
     * Returns:
     *     True when written.
     *
     * Side effects:
     *     Rewrites config files (comments kept); reloads settings.
     *
     * Raises:
     *     None (failures are logged).
     */
    static boolean save(
            Map<String, Map<String, String>> changes
    ) {
        try {
            SettingsFile.update(LithoDeltasMod.configFolder().resolve("world.properties"), changes.get("world"));
            SettingsFile.update(LithoDeltasMod.configFolder().resolve("delta-lab.properties"), changes.get("lab"));
            LithoDeltasMod.reload();

            return true;
        } catch (IOException failure) {
            System.err.println("[lithodeltas] cannot save settings: " + failure);

            return false;
        }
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

    /**
     * A bundled file from the mod jar (lithodeltas/defaults/).
     *
     * Args:
     *     name
     *         File name.
     *
     * Returns:
     *     Its settings.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalStateException
     *         If it is missing or unreadable.
     */
    static DeltaSettings bundled(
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
}

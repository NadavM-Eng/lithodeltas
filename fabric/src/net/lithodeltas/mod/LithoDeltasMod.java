package net.lithodeltas.mod;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.lithodeltas.delta.DeltaSettings;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

/**
 * Mod entry point: loads the settings and registers the delta density type.
 */
public final class LithoDeltasMod implements ModInitializer {

    private static volatile DeltaWorld.Settings settings;

    /**
     * The loaded settings (null until the mod has initialized).
     *
     * Args:
     *     None
     *
     * Returns:
     *     The settings, or null.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public static DeltaWorld.Settings settings() {
        return settings;
    }

    /**
     * Set the settings directly (used by the offline world preview).
     *
     * Args:
     *     loaded
     *         The settings.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Replaces the settings used by new worlds.
     *
     * Raises:
     *     None
     */
    public static void useSettings(
            DeltaWorld.Settings loaded
    ) {
        settings = loaded;
    }

    /**
     * The mod's config folder (config/lithodeltas).
     *
     * Args:
     *     None
     *
     * Returns:
     *     The folder.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public static Path configFolder() {
        return FabricLoader.getInstance().getConfigDir().resolve("lithodeltas");
    }

    /**
     * (Re)load the settings from config/lithodeltas, writing the bundled defaults there the
     * first time; worlds created afterwards use them. Plans of earlier settings are dropped.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May create config files; replaces the settings; clears planned deltas.
     *
     * Raises:
     *     IOException
     *         If a config file cannot be read or written.
     */
    public static void reload() throws IOException {
        Path folder = configFolder();

        Files.createDirectories(folder);

        DeltaSettings lab = withDefaults(DeltaSettings.load(defaultFile(folder, "delta-lab.properties")),
                "delta-lab.properties");
        DeltaSettings world = withDefaults(DeltaSettings.load(defaultFile(folder, "world.properties")),
                "world.properties");

        settings = new DeltaWorld.Settings(lab, world);
        DeltaWorld.forgetPlans();
    }

    /**
     * Load settings from config/lithodeltas (writing the defaults there the first time) and
     * register the lithodeltas:delta density type.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Creates config files; registers a density function type.
     *
     * Raises:
     *     IllegalStateException
     *         If a config file cannot be read or written.
     */
    @Override
    public void onInitialize() {
        Path folder = FabricLoader.getInstance().getConfigDir().resolve("lithodeltas");

        try {
            reload();
            DeltaWorld.useCacheFolder(configFolder().resolve("cache"));
        } catch (IOException failure) {
            throw new IllegalStateException("lithodeltas: cannot load settings", failure);
        }

        Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE, Identifier.parse("lithodeltas:delta"),
                DeltaDensity.CODEC.codec());
        Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE, Identifier.parse("lithodeltas:river_input"),
                DeltaRiverInput.CODEC.codec());
    }

    /**
     * Path of a config file, copying the bundled default there if it is missing.
     *
     * Args:
     *     folder
     *         The config folder.
     *     name
     *         File name.
     *
     * Returns:
     *     The file path.
     *
     * Side effects:
     *     May write the default file.
     *
     * Raises:
     *     IOException
     *         If the default cannot be copied.
     */
    private static Path defaultFile(
            Path folder,
            String name
    ) throws IOException {
        Path file = folder.resolve(name);

        if (!Files.exists(file)) {
            try (InputStream in = LithoDeltasMod.class.getResourceAsStream("/lithodeltas/defaults/" + name)) {
                if (in == null) {
                    throw new IOException("missing bundled default " + name);
                }

                Files.copy(in, file);
            }
        }

        return file;
    }

    /**
     * Fill settings missing from the user's file (added in a newer version) with the bundled
     * defaults; the user's values win where both exist.
     *
     * Args:
     *     user
     *         Settings read from the config folder.
     *     name
     *         Bundled default file name.
     *
     * Returns:
     *     The complete settings.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IOException
     *         If the bundled default is missing or unreadable.
     */
    private static DeltaSettings withDefaults(
            DeltaSettings user,
            String name
    ) throws IOException {
        try (InputStream in = LithoDeltasMod.class.getResourceAsStream("/lithodeltas/defaults/" + name)) {
            if (in == null) {
                throw new IOException("missing bundled default " + name);
            }

            return DeltaSettings.load(in).withOverrides(user.asMap());
        }
    }
}

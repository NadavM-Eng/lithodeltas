package net.lithodeltas.mod;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceOrTagArgument;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;

/**
 * The delta commands:
 *     /locate delta [biome or #tag] [distance]   nearest delta inheriting that biome
 *     /lithodeltas survey [distance]             every delta around you, written to a file
 * Searches run in the background (one at a time) and report back in chat.
 */
public final class DeltaCommands {

    private static final AtomicBoolean RUNNING = new AtomicBoolean();

    private DeltaCommands() {
    }

    /**
     * Add the commands to a dispatcher (merged into the existing /locate).
     *
     * Args:
     *     dispatcher
     *         The server's command dispatcher.
     *     context
     *         Registry access for the biome argument.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Registers commands.
     *
     * Raises:
     *     None
     */
    public static void register(
            CommandDispatcher<CommandSourceStack> dispatcher,
            CommandBuildContext context
    ) {
        int maxDistance = LithoDeltasMod.settings().world().integer("locate.max_distance");

        dispatcher.register(Commands.literal("locate")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("delta")
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .executes(command -> locate(command, null, defaultDistance()))
                        .then(Commands.argument("biome", ResourceOrTagArgument.resourceOrTag(context, Registries.BIOME))
                                .executes(command -> locate(command, biome(command), defaultDistance()))
                                .then(Commands.argument("distance", IntegerArgumentType.integer(1, maxDistance))
                                        .executes(command -> locate(command, biome(command),
                                                IntegerArgumentType.getInteger(command, "distance")))))));

        dispatcher.register(Commands.literal("lithodeltas")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("survey")
                        .executes(command -> survey(command, LithoDeltasMod.settings().world().integer("survey.default_distance")))
                        .then(Commands.argument("distance", IntegerArgumentType.integer(1, maxDistance))
                                .executes(command -> survey(command, IntegerArgumentType.getInteger(command, "distance"))))));
    }

    /**
     * The default search distance from the settings.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Blocks.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static int defaultDistance() {
        return LithoDeltasMod.settings().world().integer("locate.default_distance");
    }

    /**
     * The biome argument of a command.
     *
     * Args:
     *     command
     *         The command context.
     *
     * Returns:
     *     The biome or tag.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     CommandSyntaxException
     *         If the argument is not a biome or biome tag.
     */
    private static ResourceOrTagArgument.Result<Biome> biome(
            CommandContext<CommandSourceStack> command
    ) throws CommandSyntaxException {
        return ResourceOrTagArgument.getResourceOrTag(command, "biome", Registries.BIOME);
    }

    /**
     * Start a background search for the nearest delta.
     *
     * Args:
     *     command
     *         The command context.
     *     wanted
     *         Which inherited biome to look for (null = any).
     *     distance
     *         Search limit in blocks.
     *
     * Returns:
     *     1 if the search started, 0 otherwise.
     *
     * Side effects:
     *     Starts a thread that reports in chat.
     *
     * Raises:
     *     None
     */
    private static int locate(
            CommandContext<CommandSourceStack> command,
            ResourceOrTagArgument.Result<Biome> wanted,
            int distance
    ) {
        CommandSourceStack source = command.getSource();
        DeltaLocator locator = locator(source);

        if (locator == null || !RUNNING.compareAndSet(false, true)) {
            return 0;
        }

        int originX = (int) Math.floor(source.getPosition().x);
        int originZ = (int) Math.floor(source.getPosition().z);
        String what = wanted == null ? "any delta" : "a delta inheriting " + wanted.asPrintable();
        Predicate<Holder<Biome>> filter = wanted == null ? null : wanted::test;

        tell(source, Component.literal(String.format(Locale.ROOT,
                "Searching for %s within %,d blocks (runs in the background)...", what, distance)));

        startThread("lithodeltas locate", () -> {
            long start = System.nanoTime();
            long[] lastReport = {start};
            DeltaLocator.Found found = locator.nearest(originX, originZ, filter, distance,
                    progress -> report(source, progress, lastReport), () -> false);
            double seconds = (System.nanoTime() - start) / 1e9;

            if (found == null) {
                tell(source, Component.literal(String.format(Locale.ROOT,
                        "No delta inheriting %s within %,d blocks (took %.1f s).",
                        wanted == null ? "any biome" : wanted.asPrintable(), distance, seconds))
                        .withStyle(ChatFormatting.RED));

                return;
            }

            int x = (int) Math.round(found.mouth().position().x());
            int z = (int) Math.round(found.mouth().position().z());
            Component where = ComponentUtils.wrapInSquareBrackets(Component.translatable("chat.coordinates", x, "~", z))
                    .withStyle(style -> style.withColor(ChatFormatting.GREEN)
                            .withClickEvent(new ClickEvent.SuggestCommand("/tp @s " + x + " ~ " + z))
                            .withHoverEvent(new HoverEvent.ShowText(Component.translatable("chat.coordinates.tooltip"))));

            tell(source, Component.literal("The nearest delta is at ")
                    .append(where)
                    .append(Component.literal(String.format(Locale.ROOT,
                            " (%,d blocks away). It inherits %s; the river is %.0f blocks wide. Took %.1f s.",
                            Math.round(found.distance()), name(found.biome()), found.mouth().width(), seconds))));
        });

        return 1;
    }

    /**
     * Start a background survey of every delta around the source, written to a CSV file and
     * summed up per inherited biome in chat.
     *
     * Args:
     *     command
     *         The command context.
     *     distance
     *         Half the square's side in blocks.
     *
     * Returns:
     *     1 if the survey started, 0 otherwise.
     *
     * Side effects:
     *     Starts a thread; writes config/lithodeltas/surveys/survey_<seed>_<x>_<z>_<distance>.csv.
     *
     * Raises:
     *     None
     */
    private static int survey(
            CommandContext<CommandSourceStack> command,
            int distance
    ) {
        CommandSourceStack source = command.getSource();
        DeltaLocator locator = locator(source);

        if (locator == null || !RUNNING.compareAndSet(false, true)) {
            return 0;
        }

        int originX = (int) Math.floor(source.getPosition().x);
        int originZ = (int) Math.floor(source.getPosition().z);
        long seed = source.getLevel().getSeed();

        tell(source, Component.literal(String.format(Locale.ROOT,
                "Surveying every delta within %,d blocks (runs in the background)...", distance)));

        startThread("lithodeltas survey", () -> {
            long start = System.nanoTime();
            long[] lastReport = {start};
            List<DeltaLocator.Found> all = locator.survey(originX, originZ, distance,
                    progress -> report(source, progress, lastReport), () -> false);
            double seconds = (System.nanoTime() - start) / 1e9;
            Map<String, int[]> perBiome = new TreeMap<>();
            Path file = FabricLoader.getInstance().getConfigDir().resolve("lithodeltas").resolve("surveys")
                    .resolve(String.format(Locale.ROOT, "survey_%d_%d_%d_%d.csv", seed, originX, originZ, distance));

            try {
                Files.createDirectories(file.getParent());

                try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                    out.write("x,z,distance,river_width,inherited_biome\n");

                    for (DeltaLocator.Found found : all) {
                        String biome = name(found.biome());

                        perBiome.computeIfAbsent(biome, ignored -> new int[1])[0]++;
                        out.write(String.format(Locale.ROOT, "%d,%d,%d,%.1f,%s%n",
                                Math.round(found.mouth().position().x()), Math.round(found.mouth().position().z()),
                                Math.round(found.distance()), found.mouth().width(), biome));
                    }
                }
            } catch (IOException failure) {
                tell(source, Component.literal("Survey could not write " + file + ": " + failure.getMessage())
                        .withStyle(ChatFormatting.RED));
            }

            StringBuilder summary = new StringBuilder();

            for (Map.Entry<String, int[]> entry : perBiome.entrySet()) {
                summary.append("\n  ").append(entry.getKey()).append(": ").append(entry.getValue()[0]);
            }

            tell(source, Component.literal(String.format(Locale.ROOT,
                    "Survey done: %d deltas in %d inherited biomes within %,d blocks (took %.1f s). Saved to %s%s",
                    all.size(), perBiome.size(), distance, seconds, file.getFileName(), summary)));
        });

        return 1;
    }

    /**
     * Build a locator for the source's world, or tell why not.
     *
     * Args:
     *     source
     *         Who ran the command.
     *
     * Returns:
     *     The locator, or null (with a failure message sent) if the world has no deltas or a
     *     search is already running.
     *
     * Side effects:
     *     May send a failure message.
     *
     * Raises:
     *     None
     */
    private static DeltaLocator locator(
            CommandSourceStack source
    ) {
        ServerLevel level = source.getLevel();
        DeltaWorld world = DeltaWorld.of(level.getChunkSource().randomState());

        if (world == null) {
            source.sendFailure(Component.literal("This dimension has no deltas."));

            return null;
        }

        if (RUNNING.get()) {
            source.sendFailure(Component.literal("A delta search is already running; wait for it to finish."));

            return null;
        }

        return new DeltaLocator(world, level.getChunkSource().getGenerator().getBiomeSource(),
                level.getChunkSource().randomState().sampler(), world.settings().world().integer("locate.threads"));
    }

    /**
     * Run a search on its own daemon thread and free the one-search lock afterwards.
     *
     * Args:
     *     name
     *         Thread name.
     *     work
     *         The search.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Starts a thread; logs failures.
     *
     * Raises:
     *     None
     */
    private static void startThread(
            String name,
            Runnable work
    ) {
        Thread thread = new Thread(() -> {
            try {
                work.run();
            } catch (RuntimeException failure) {
                System.err.println("[lithodeltas] " + name + " failed: " + failure);
                failure.printStackTrace();
            } finally {
                RUNNING.set(false);
            }
        }, name);

        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Send a progress line, at most once per locate.progress_seconds.
     *
     * Args:
     *     source
     *         Who ran the command.
     *     progress
     *         How far the search has got.
     *     lastReport
     *         Time of the last report (updated).
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May send a chat message.
     *
     * Raises:
     *     None
     */
    private static void report(
            CommandSourceStack source,
            DeltaLocator.Progress progress,
            long[] lastReport
    ) {
        long now = System.nanoTime();
        double every = LithoDeltasMod.settings().world().num("locate.progress_seconds");

        if ((now - lastReport[0]) / 1e9 < every) {
            return;
        }

        lastReport[0] = now;

        double done = Math.pow((double) progress.searchedDistance() / progress.maxDistance(), 2) * 100;

        tell(source, Component.literal(String.format(Locale.ROOT,
                "...checked everything within %,d blocks (%.0f%% of the area, %d regions)",
                progress.searchedDistance(), done, progress.regions())).withStyle(ChatFormatting.GRAY));
    }

    /**
     * Send a message to the source on the server thread.
     *
     * Args:
     *     source
     *         Who ran the command.
     *     message
     *         The message.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Sends a chat message.
     *
     * Raises:
     *     None
     */
    private static void tell(
            CommandSourceStack source,
            Component message
    ) {
        source.getServer().execute(() -> source.sendSuccess(() -> message, false));
    }

    /**
     * A biome's id as text.
     *
     * Args:
     *     biome
     *         The biome.
     *
     * Returns:
     *     The id, or "unknown".
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static String name(
            Holder<Biome> biome
    ) {
        return biome.unwrapKey().map(key -> key.identifier().toString()).orElse("unknown");
    }
}

package net.lithodeltas.mod;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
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
import net.lithodeltas.delta.DeltaSettings;
import net.lithodeltas.world.PreviewScene;
import net.lithodeltas.world.RecordedTerrain;
import net.lithodeltas.world.RiverMouth;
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

    private static final DateTimeFormatter SURVEY_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT);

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
                                .executes(command -> survey(command, IntegerArgumentType.getInteger(command, "distance")))))
                .then(Commands.literal("capture")
                        .executes(DeltaCommands::capture)));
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

        tell(source, gray(String.format(Locale.ROOT,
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

            tell(source, Component.literal("Delta found").withStyle(ChatFormatting.GOLD)
                    .append(gray(String.format(Locale.ROOT, "  (searched for %.1f s)", seconds))));
            tell(source, gray(" Location: ")
                    .append(coordinates(found))
                    .append(Component.literal(String.format(Locale.ROOT, "  %,d blocks away", Math.round(found.distance())))
                            .withStyle(ChatFormatting.YELLOW)));
            tell(source, gray(" Inherits: ").append(biomeName(found.biome())));
            tell(source, gray(" River width: ")
                    .append(Component.literal(String.format(Locale.ROOT, "%.0f blocks", found.mouth().width()))
                            .withStyle(ChatFormatting.WHITE)));
        });

        return 1;
    }

    /**
     * Record the delta nearest to the player for the settings screen's preview: its river
     * mouth, the world seed and the terrain around it (capture.* settings), saved to
     * config/lithodeltas/<capture.file>. The preview then shows that delta as the game would
     * place it with the settings on the screen. Runs in the background.
     *
     * Args:
     *     command
     *         The command context.
     *
     * Returns:
     *     1 if recording started, 0 otherwise.
     *
     * Side effects:
     *     Starts a thread that writes the recording and reports in chat.
     *
     * Raises:
     *     None
     */
    private static int capture(
            CommandContext<CommandSourceStack> command
    ) {
        CommandSourceStack source = command.getSource();
        DeltaLocator locator = locator(source);
        DeltaWorld world = DeltaWorld.of(source.getLevel().getChunkSource().randomState());

        if (locator == null || world == null || !RUNNING.compareAndSet(false, true)) {
            return 0;
        }

        DeltaSettings settings = world.settings().world();
        int originX = (int) Math.floor(source.getPosition().x);
        int originZ = (int) Math.floor(source.getPosition().z);
        int distance = settings.integer("capture.search_distance");

        tell(source, gray(String.format(Locale.ROOT,
                "Recording the delta nearest to you for the settings preview (within %,d blocks, runs in the background)...", distance)));

        startThread("lithodeltas capture", () -> {
            long start = System.nanoTime();
            DeltaLocator.Found found = locator.nearest(originX, originZ, null, distance, progress -> { }, () -> false);

            if (found == null) {
                tell(source, Component.literal(String.format(Locale.ROOT,
                        "No delta within %,d blocks to record.", distance)).withStyle(ChatFormatting.RED));

                return;
            }

            RiverMouth mouth = found.mouth();
            int half = settings.integer("capture.half_size");
            int samples = 2 * half / settings.integer("capture.step") + 1;
            long[] lastReport = {start};
            RecordedTerrain terrain = RecordedTerrain.record(world.terrain(),
                    (int) Math.round(mouth.position().x()), (int) Math.round(mouth.position().z()),
                    half, settings.integer("capture.step"), settings.integer("locate.threads") > 0
                            ? settings.integer("locate.threads") : Math.max(1, Runtime.getRuntime().availableProcessors() - 2),
                    rows -> reportRows(source, rows, samples, lastReport));
            String label = String.format(Locale.ROOT, "%d, %d (%s), recorded %s",
                    Math.round(mouth.position().x()), Math.round(mouth.position().z()), name(found.biome()),
                    java.time.LocalDate.now());
            PreviewScene scene = new PreviewScene(world.seed(), mouth, terrain, label, settings.num("rivers.size_multiplier"));
            Path file = LithoDeltasMod.configFolder().resolve(settings.text("capture.file").trim());

            try {
                scene.save(file);
            } catch (IOException failure) {
                tell(source, Component.literal("Could not save the recording: " + failure.getMessage()).withStyle(ChatFormatting.RED));

                return;
            }

            double seconds = (System.nanoTime() - start) / 1e9;
            tell(source, Component.literal("Delta recorded for the settings preview").withStyle(ChatFormatting.GOLD)
                    .append(gray(String.format(Locale.ROOT, "  (%.1f s)", seconds))));
            tell(source, gray(" Location: ").append(coordinates(found)));
            tell(source, gray(" Saved to config/lithodeltas/" + file.getFileName()
                    + ". Open the mod's settings to see this delta in the preview."));
        });

        return 1;
    }

    /**
     * Report recording progress in chat about every 5 seconds.
     *
     * Args:
     *     source
     *         Who asked.
     *     rows
     *         Rows recorded so far.
     *     total
     *         Rows in all.
     *     lastReport
     *         System.nanoTime() of the last report (updated).
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May send a chat line.
     *
     * Raises:
     *     None
     */
    private static void reportRows(
            CommandSourceStack source,
            int rows,
            int total,
            long[] lastReport
    ) {
        long now = System.nanoTime();

        synchronized (lastReport) {
            if (now - lastReport[0] < 5_000_000_000L) {
                return;
            }

            lastReport[0] = now;
        }

        tell(source, gray(String.format(Locale.ROOT, "  ...recorded %d%% of the area", 100 * rows / total)));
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
     *     Starts a thread; writes
     *     config/lithodeltas/surveys/survey_<seed>_<x>_<z>_<distance>_<yyyyMMdd-HHmmss>.csv
     *     (the date and time keep every run; before 0.13.1 a repeated survey overwrote the last).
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

        tell(source, gray(String.format(Locale.ROOT,
                "Surveying every delta within %,d blocks (runs in the background)...", distance)));

        startThread("lithodeltas survey", () -> {
            long start = System.nanoTime();
            long[] lastReport = {start};
            List<DeltaLocator.Found> all = locator.survey(originX, originZ, distance,
                    progress -> report(source, progress, lastReport), () -> false);
            double seconds = (System.nanoTime() - start) / 1e9;
            Map<String, List<DeltaLocator.Found>> perBiome = new TreeMap<>();
            String stamp = LocalDateTime.now().format(SURVEY_STAMP);
            String fileName = String.format(Locale.ROOT, "survey_%d_%d_%d_%d_%s.csv",
                    seed, originX, originZ, distance, stamp);
            Path file = FabricLoader.getInstance().getConfigDir().resolve("lithodeltas").resolve("surveys")
                    .resolve(fileName);

            for (DeltaLocator.Found found : all) {
                perBiome.computeIfAbsent(name(found.biome()), ignored -> new java.util.ArrayList<>()).add(found);
            }

            try {
                Files.createDirectories(file.getParent());

                try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                    out.write("x,z,distance,river_width,inherited_biome\n");

                    for (DeltaLocator.Found found : all) {
                        out.write(String.format(Locale.ROOT, "%d,%d,%d,%.1f,%s%n",
                                Math.round(found.mouth().position().x()), Math.round(found.mouth().position().z()),
                                Math.round(found.distance()), found.mouth().width(), name(found.biome())));
                    }
                }
            } catch (IOException failure) {
                tell(source, Component.literal("Survey could not write " + file + ": " + failure.getMessage())
                        .withStyle(ChatFormatting.RED));
            }

            tell(source, Component.literal(String.format(Locale.ROOT,
                    "Survey done: %d deltas, %d inherited biomes", all.size(), perBiome.size()))
                    .withStyle(ChatFormatting.GOLD)
                    .append(gray(String.format(Locale.ROOT, "  (within %,d blocks, %.1f s)", distance, seconds))));

            List<List<DeltaLocator.Found>> groups = new java.util.ArrayList<>(perBiome.values());

            groups.sort((a, b) -> b.size() - a.size());

            for (List<DeltaLocator.Found> group : groups) {
                DeltaLocator.Found nearest = group.get(0);

                tell(source, Component.literal(String.format(Locale.ROOT, " %3d x ", group.size()))
                        .withStyle(ChatFormatting.YELLOW)
                        .append(biomeName(nearest.biome()))
                        .append(gray("  nearest "))
                        .append(coordinates(nearest))
                        .append(gray(String.format(Locale.ROOT, " %,d blocks", Math.round(nearest.distance())))));
            }

            tell(source, gray("Full list saved to config/lithodeltas/surveys/" + file.getFileName()));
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
                progress.searchedDistance(), done, progress.regions())).withStyle(ChatFormatting.DARK_GRAY));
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
     * Gray text for labels and side notes.
     *
     * Args:
     *     text
     *         The text.
     *
     * Returns:
     *     The component.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static net.minecraft.network.chat.MutableComponent gray(
            String text
    ) {
        return Component.literal(text).withStyle(ChatFormatting.GRAY);
    }

    /**
     * A delta's coordinates in green brackets; clicking puts a /tp command in the chat box.
     *
     * Args:
     *     found
     *         The delta.
     *
     * Returns:
     *     The component.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static Component coordinates(
            DeltaLocator.Found found
    ) {
        int x = (int) Math.round(found.mouth().position().x());
        int z = (int) Math.round(found.mouth().position().z());

        return ComponentUtils.wrapInSquareBrackets(Component.translatable("chat.coordinates", x, "~", z))
                .withStyle(style -> style.withColor(ChatFormatting.GREEN)
                        .withClickEvent(new ClickEvent.SuggestCommand("/tp @s " + x + " ~ " + z))
                        .withHoverEvent(new HoverEvent.ShowText(Component.translatable("chat.coordinates.tooltip"))));
    }

    /**
     * A biome's display name in aqua (from the language files, else made from its id, e.g.
     * "Mediterranean Steppe"); hovering shows the id.
     *
     * Args:
     *     biome
     *         The biome.
     *
     * Returns:
     *     The component.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static Component biomeName(
            Holder<Biome> biome
    ) {
        String id = name(biome);
        String key = "biome." + id.replace(':', '.');

        StringBuilder pretty = new StringBuilder();

        for (String word : id.substring(id.indexOf(':') + 1).split("_")) {
            if (!word.isEmpty()) {
                pretty.append(pretty.isEmpty() ? "" : " ").append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
            }
        }

        return Component.translatableWithFallback(key, pretty.toString())
                .withStyle(style -> style.withColor(ChatFormatting.AQUA)
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal(id))));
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

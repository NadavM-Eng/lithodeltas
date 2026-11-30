import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import net.lithodeltas.delta.DeltaSettings;
import net.lithodeltas.world.DeltaPreview;

/**
 * Offline test of the Mod Menu preview (no Minecraft needed).
 *
 * Checks:
 *     1. the default preview shows water and land (a real delta was drawn)
 *     2. the same settings always give the same picture
 *     3. each kind of slider change changes the picture
 *     4. the first picture (draft) of every case appears within the limit
 *     5. the finished live picture equals a normal full plan (render)
 *     6. asking the live preview to stop ends it quickly
 * Writes one PNG per case to the output folder, so the pictures can be looked at.
 *
 * Usage:
 *     java PreviewTest <config folder> <output folder> <slowest allowed ms>
 * Exit code 0 when every check passed.
 */
public final class PreviewTest {

    private static final List<Boolean> RESULTS = new ArrayList<>();

    /**
     * Run every check.
     *
     * Args:
     *     args
     *         Config folder, output folder, slowest allowed milliseconds.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes PNG files; prints the report; exits with 1 on failure.
     *
     * Raises:
     *     Exception
     *         When a file cannot be read or written.
     */
    public static void main(
            String[] args
    ) throws Exception {
        Path config = Path.of(args[0]);
        Path out = Path.of(args[1]);
        long slowestAllowed = Long.parseLong(args[2]);

        DeltaSettings lab = DeltaSettings.load(config.resolve("delta-lab.properties"));
        DeltaSettings world = DeltaSettings.load(config.resolve("mouths.properties"));
        DeltaSettings preview = DeltaSettings.load(config.resolve("menu.properties"));

        Files.createDirectories(out);

        Map<String, DeltaSettings[]> inputs = new LinkedHashMap<>();
        inputs.put("default", new DeltaSettings[] {lab, world});
        inputs.put("river-1x", new DeltaSettings[] {lab, with(world, "rivers.size_multiplier", "1")});
        inputs.put("river-4x", new DeltaSettings[] {lab, with(world, "rivers.size_multiplier", "4")});
        inputs.put("delta-size-1.0", new DeltaSettings[] {with(lab, "delta.size_multiplier", "1.0"), world});
        inputs.put("complexity-1.0", new DeltaSettings[] {with(lab, "delta.complexity", "1.0"), world});
        inputs.put("marsh-0", new DeltaSettings[] {with(lab, "marsh.amount", "0"), world});

        Map<String, DeltaPreview.Picture> cases = new LinkedHashMap<>();
        long slowestFirst = 0;

        for (Map.Entry<String, DeltaSettings[]> entry : inputs.entrySet()) {
            List<DeltaPreview.Picture> shown = new ArrayList<>();
            DeltaPreview.Picture done = DeltaPreview.renderLive(entry.getValue()[0], entry.getValue()[1], preview,
                    shown::add, () -> false);
            DeltaPreview.Picture first = shown.get(0);
            cases.put(entry.getKey(), done);
            save(done, out.resolve(entry.getKey() + ".png"));

            if (first.draft()) {
                save(first, out.resolve(entry.getKey() + "-draft.png"));
            }

            slowestFirst = Math.max(slowestFirst, first.millis());
            System.out.printf("  %-16s river %5.1f blocks, %4d across: first picture %5d ms (%s), finished %6d ms after %2d tries, planner checks %s%n",
                    entry.getKey(), done.riverWidth(), done.blocksWide(), first.millis(), first.draft() ? "draft" : "final",
                    done.millis(), done.attempt() + 1, done.passed() ? "passed" : "FAILED (best try shown, as in game)");
        }

        cases.put("default-again", DeltaPreview.render(lab, world, preview));

        int[] base = cases.get("default").argb();
        long water = Arrays.stream(base).filter(PreviewTest::isBlue).count();
        long land = base.length - water;
        check("default shows water and land", water > base.length / 20 && land > base.length / 20,
                "water " + (100 * water / base.length) + "%, other " + (100 * land / base.length) + "%");
        check("same settings, same picture", Arrays.equals(base, DeltaPreview.render(lab, world, preview).argb()), "default drawn twice");

        for (String name : List.of("river-1x", "river-4x", "delta-size-1.0", "complexity-1.0", "marsh-0")) {
            check("slider change shows: " + name, !Arrays.equals(base, cases.get(name).argb()), "picture differs from default");
        }

        check("first picture fast enough for live redraw", slowestFirst <= slowestAllowed,
                "slowest first picture " + slowestFirst + " ms, limit " + slowestAllowed + " ms");
        check("live finished picture = full plan", Arrays.equals(base, cases.get("default-again").argb()),
                "renderLive vs render, default settings");

        long stopStart = System.nanoTime();
        List<DeltaPreview.Picture> beforeStop = new ArrayList<>();
        DeltaPreview.Picture stopped = DeltaPreview.renderLive(lab, world, preview, beforeStop::add, () -> !beforeStop.isEmpty());
        long stopMillis = (System.nanoTime() - stopStart) / 1_000_000;
        check("stop ends the live preview", stopped == null && stopMillis <= 2 * slowestAllowed,
                "stopped after the first picture, returned in " + stopMillis + " ms");

        long passed = RESULTS.stream().filter(ok -> ok).count();
        System.out.printf("%n%d of %d checks passed%n", passed, RESULTS.size());

        if (passed != RESULTS.size()) {
            System.exit(1);
        }
    }

    /**
     * Settings with one value changed.
     *
     * Args:
     *     settings
     *         The settings.
     *     key
     *         Key to change.
     *     value
     *         New value.
     *
     * Returns:
     *     New settings.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static DeltaSettings with(
            DeltaSettings settings,
            String key,
            String value
    ) {
        return settings.withOverrides(Map.of(key, value));
    }

    /**
     * Whether a pixel is mostly blue (water).
     *
     * Args:
     *     argb
     *         Pixel.
     *
     * Returns:
     *     True for water-coloured pixels.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static boolean isBlue(
            int argb
    ) {
        int red = (argb >> 16) & 255;
        int blue = argb & 255;

        return blue > red + 20;
    }

    /**
     * Save a picture as PNG.
     *
     * Args:
     *     picture
     *         The picture.
     *     file
     *         Target file.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes the file.
     *
     * Raises:
     *     Exception
     *         When the file cannot be written.
     */
    private static void save(
            DeltaPreview.Picture picture,
            Path file
    ) throws Exception {
        int size = picture.size();
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, size, size, picture.argb(), 0, size);
        ImageIO.write(image, "png", file.toFile());
    }

    /**
     * Record and print one check.
     *
     * Args:
     *     name
     *         Check name.
     *     ok
     *         Whether it passed.
     *     detail
     *         What was found.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Prints a line; remembers the result.
     *
     * Raises:
     *     None
     */
    private static void check(
            String name,
            boolean ok,
            String detail
    ) {
        RESULTS.add(ok);
        System.out.println("[" + (ok ? "PASS" : "FAIL") + "] " + name + ": " + detail);
    }
}

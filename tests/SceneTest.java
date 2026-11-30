import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.imageio.ImageIO;

import net.lithodeltas.delta.DeltaSettings;
import net.lithodeltas.delta.Vec2;
import net.lithodeltas.world.DeltaPreview;
import net.lithodeltas.world.PreviewScene;
import net.lithodeltas.world.RecordedTerrain;
import net.lithodeltas.world.RiverMouth;
import net.lithodeltas.world.TerrainSampler;

/**
 * Offline test of the recorded-delta preview (/lithodeltas capture) with a made-up world: a
 * straight river flowing south into the sea, answered through the same TerrainSampler
 * questions the game asks (rivers noise, continents noise, ground height).
 *
 * Checks:
 *     1. the recording returns the original values at its sample points
 *     2. a saved and loaded recording is identical
 *     3. plan + game placement + drawing works: only the placed delta is ever shown (never
 *        the unplaced draft), with sea, land and delta land
 *     4. the river size setting changes the placed picture
 *
 * Usage:
 *     java SceneTest <config folder> <output folder>
 * Exit code 0 when every check passed.
 */
public final class SceneTest {

    private static final List<Boolean> RESULTS = new ArrayList<>();

    /**
     * A made-up world: river along x = 0 from the north, coast at z = 0, sea to the south.
     */
    static final class StraightRiver implements TerrainSampler {

        @Override
        public double river(double x, double z) {
            return x * 0.033 / 10.0;
        }

        @Override
        public double continents(double x, double z) {
            return -0.19 - z * 0.0005;
        }

        @Override
        public int groundHeight(int x, int z) {
            if (z > 0) {
                return 61 - (int) Math.min(20, z / 8.0);
            }

            if (Math.abs(x) < 10) {
                return 58;
            }

            return 64 + (int) Math.min(30, -z / 40.0) + Math.abs(x) / 100;
        }
    }

    /**
     * Run every check.
     *
     * Args:
     *     args
     *         Config folder, output folder.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes a recording and pictures; prints the report; exits with 1 on failure.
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
        Files.createDirectories(out);

        DeltaSettings lab = DeltaSettings.load(config.resolve("delta-lab.properties"));
        DeltaSettings world = DeltaSettings.load(config.resolve("mouths.properties"));
        DeltaSettings menu = DeltaSettings.load(config.resolve("menu.properties"));
        StraightRiver real = new StraightRiver();

        RecordedTerrain terrain = RecordedTerrain.record(real, 0, 0, 1200, 4, 4, rows -> { });
        boolean exact = true;

        for (int z = -1200; z <= 1200; z += 200) {
            for (int x = -1200; x <= 1200; x += 200) {
                exact &= Math.abs(terrain.river(x, z) - real.river(x, z)) < 1e-6;
                exact &= Math.abs(terrain.continents(x, z) - real.continents(x, z)) < 1e-6;
                exact &= terrain.groundHeight(x, z) == real.groundHeight(x, z);
            }
        }

        check("recording returns the original values at sample points", exact, "rivers, continents, ground on a 200-block grid");

        List<Vec2> line = new ArrayList<>();

        for (int z = 0; z >= -900; z -= 4) {
            line.add(new Vec2(0, z));
        }

        RiverMouth mouth = new RiverMouth(new Vec2(0, 0), new Vec2(0, 1), new Vec2(0, 1), 20, line, new Vec2(0, 0));
        PreviewScene scene = new PreviewScene(12345L, mouth, terrain, "made-up straight river", world.num("rivers.size_multiplier"));
        Path file = out.resolve("scene.bin.gz");
        scene.save(file);
        PreviewScene loaded = PreviewScene.load(file);

        boolean same = loaded.worldSeed() == scene.worldSeed() && loaded.mouth().equals(scene.mouth())
                && loaded.riverMultiplier() == scene.riverMultiplier()
                && loaded.terrain().groundHeight(123, -456) == terrain.groundHeight(123, -456)
                && loaded.terrain().river(77.5, -33.25) == terrain.river(77.5, -33.25);
        check("saved and loaded recording is identical", same, Files.size(file) / 1024 + " KB file");

        List<DeltaPreview.Picture> shown = new ArrayList<>();
        DeltaPreview.Picture done = DeltaPreview.renderScene(lab, world, menu, loaded, shown::add, () -> false);
        boolean placedOnly = !shown.isEmpty() && shown.stream().noneMatch(DeltaPreview.Picture::draft);
        check("only the placed delta is shown, never the unplaced draft", placedOnly && done != null,
                shown.size() + " pictures, finished after " + (done == null ? "-" : done.millis() + " ms"));

        int[] pixels = done.argb();
        int sea = DeltaPreview.color(menu, "sea_deep");
        int plain = DeltaPreview.color(menu, "land_plain");
        long seaish = Arrays.stream(pixels).filter(p -> (p & 255) > ((p >> 16) & 255) + 20).count();
        long plainLand = Arrays.stream(pixels).filter(p -> p == plain).count();
        long deltaLand = pixels.length - seaish - plainLand;
        check("placed picture has sea, land around and delta land", seaish > pixels.length / 20 && plainLand > 0 && deltaLand > pixels.length / 50,
                "water " + 100 * seaish / pixels.length + "%, land around " + 100 * plainLand / pixels.length
                        + "%, delta land " + 100 * deltaLand / pixels.length + "%");
        save(done, out.resolve("placed.png"));

        DeltaSettings wider = world.withOverrides(java.util.Map.of("rivers.size_multiplier", "3"));
        DeltaPreview.Picture widerPicture = DeltaPreview.renderScene(lab, wider, menu, loaded, p -> { }, () -> false);
        check("river size setting changes the placed picture", !Arrays.equals(pixels, widerPicture.argb()),
                "river " + done.riverWidth() + " -> " + widerPicture.riverWidth() + " blocks");

        checkNotShownList(lab, world, menu, loaded, pixels);

        long passed = RESULTS.stream().filter(ok -> ok).count();
        System.out.printf("%n%d of %d checks passed%n", passed, RESULTS.size());

        if (passed != RESULTS.size()) {
            System.exit(1);
        }
    }

    /**
     * With a recording, every setting on the screen must change the placed picture exactly
     * when it is not in preview.not_shown (so the screen's grey marking tells the truth).
     *
     * Args:
     *     lab
     *         Lab settings.
     *     world
     *         World settings.
     *     menu
     *         menu.properties.
     *     scene
     *         The recording.
     *     base
     *         The placed picture with unchanged settings.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Reports one result.
     *
     * Raises:
     *     None
     */
    private static void checkNotShownList(
            DeltaSettings lab,
            DeltaSettings world,
            DeltaSettings menu,
            PreviewScene scene,
            int[] base
    ) {
        java.util.Set<String> notShown = new java.util.HashSet<>();

        for (String key : menu.text("preview.not_shown").split(",")) {
            notShown.add(key.trim());
        }

        List<String> wrong = new ArrayList<>();

        for (net.lithodeltas.menu.MenuEntry entry : net.lithodeltas.menu.MenuSpec.parse(menu).entries()) {
            DeltaSettings file = entry.file().equals("lab") ? lab : world;
            String now = file.text(entry.key()).trim();
            String other;

            if (entry.isChoice()) {
                other = entry.options().stream().filter(option -> !option.equals(now)).findFirst().orElseThrow();
            } else {
                double value = Double.parseDouble(now);
                double target = Math.abs(value - entry.min()) > Math.abs(value - entry.max()) ? entry.min() : entry.max();
                other = net.lithodeltas.menu.MenuState.format(target, entry.isInt());
            }

            java.util.Map<String, String> change = java.util.Map.of(entry.key(), other);
            DeltaSettings changedLab = entry.file().equals("lab") ? lab.withOverrides(change) : lab;
            DeltaSettings changedWorld = entry.file().equals("world") ? world.withOverrides(change) : world;
            int[] picture = DeltaPreview.renderScene(changedLab, changedWorld, menu, scene, p -> { }, () -> false).argb();
            boolean changes = !Arrays.equals(base, picture);
            boolean marked = notShown.contains(entry.key());

            if (changes == marked) {
                wrong.add(entry.label() + (changes ? " changes the preview but is marked not shown" : " shows nothing but is not marked"));
            }
        }

        check("grey 'not shown' marking matches what the preview shows", wrong.isEmpty(), "wrong: " + wrong);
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

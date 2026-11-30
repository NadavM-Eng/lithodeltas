package net.lithodeltas.world;

import net.lithodeltas.delta.DeltaGenerator;
import net.lithodeltas.delta.DeltaSettings;
import net.lithodeltas.delta.TerrainMap;

/**
 * The Mod Menu preview: one delta planned exactly as the game would plan it for a river of a
 * sample width, drawn top-down into a picture. No Minecraft code, so it can be tested offline.
 *
 * Flow:
 *     1. River width = preview.river_width_at_1x x rivers.size_multiplier (the River tab).
 *     2. Lab settings scaled to that river with RiverScaling (the game's own scaling).
 *     3. DeltaGenerator plans the delta for preview.seed (same planner as the world).
 *     4. Each pixel shows one map column: water by depth, sand, grass by height, marsh,
 *        and a dot of colour where a tree, bush, reed, flower or lily pad stands.
 * All colours and numbers come from the preview.* keys of menu.properties.
 */
public final class DeltaPreview {

    /**
     * One drawn preview.
     *
     * Args:
     *     size
     *         Width and height of the picture in pixels.
     *     argb
     *         Pixels, row by row, 0xAARRGGBB.
     *     riverWidth
     *         The sample river's width in blocks.
     *     blocksWide
     *         How many blocks the picture spans across.
     *     passed
     *         Whether the planned delta passed every planner check.
     *     millis
     *         Time taken to plan and draw.
     *     draft
     *         True for the quick first attempt shown while the planner keeps working.
     *     attempt
     *         Planner attempt shown (0 = first).
     */
    public record Picture(
            int size,
            int[] argb,
            double riverWidth,
            int blocksWide,
            boolean passed,
            long millis,
            boolean draft,
            int attempt
    ) {
    }

    /**
     * Not instantiated.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Nothing.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private DeltaPreview() {
    }

    /**
     * Plan and draw one preview.
     *
     * Args:
     *     lab
     *         Lab (delta shape) settings, as currently set in the menu.
     *     world
     *         World settings, as currently set in the menu.
     *     preview
     *         The preview.* settings (menu.properties).
     *
     * Returns:
     *     The picture.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When a needed setting is missing or invalid.
     */
    public static Picture render(
            DeltaSettings lab,
            DeltaSettings world,
            DeltaSettings preview
    ) {
        long started = System.nanoTime();
        double riverWidth = sampleRiverWidth(world, preview);
        DeltaSettings scaled = RiverScaling.scaledToRiver(lab, world, riverWidth);
        DeltaGenerator.Result result = new DeltaGenerator(scaled).generate(preview.integer("preview.seed"));

        return picture(result, preview, riverWidth, started, false);
    }

    /**
     * Plan and draw one preview live: the first planner attempt is handed over at once as a
     * draft, the finished delta (the same one render() gives) when the planner is done.
     * Meant to run on a background thread; the menu asks it to stop when a slider moves.
     *
     * Args:
     *     lab
     *         Lab (delta shape) settings, as currently set in the menu.
     *     world
     *         World settings, as currently set in the menu.
     *     preview
     *         The preview.* settings (menu.properties).
     *     onPicture
     *         Receives the draft, then the finished picture.
     *     stop
     *         True when the result is no longer wanted.
     *
     * Returns:
     *     The finished picture, or null when stopped before it was ready.
     *
     * Side effects:
     *     Calls onPicture.
     *
     * Raises:
     *     IllegalArgumentException
     *         When a needed setting is missing or invalid.
     */
    public static Picture renderLive(
            DeltaSettings lab,
            DeltaSettings world,
            DeltaSettings preview,
            java.util.function.Consumer<Picture> onPicture,
            java.util.function.BooleanSupplier stop
    ) {
        long started = System.nanoTime();
        double riverWidth = sampleRiverWidth(world, preview);
        DeltaSettings scaled = RiverScaling.scaledToRiver(lab, world, riverWidth);

        DeltaGenerator.Result result = new DeltaGenerator(scaled).generate(
                preview.integer("preview.seed"),
                attempt -> {
                    boolean firstAndNotFinal = attempt.attempt() == 0 && !attempt.report().passed();

                    if (firstAndNotFinal && !stop.getAsBoolean()) {
                        onPicture.accept(picture(attempt, preview, riverWidth, started, true));
                    }
                },
                stop);

        if (result == null || stop.getAsBoolean()) {
            return null;
        }

        Picture done = picture(result, preview, riverWidth, started, false);
        onPicture.accept(done);

        return done;
    }

    /**
     * Plan, place and draw the delta of a recorded real mouth, exactly as the game would with
     * these settings: the real river's width (scaled by the river size setting), the real
     * delta seed, the game's planner, then the game's DeltaPlacement on the recorded terrain.
     * Only the placed delta is handed over: the unplaced plan looks like another delta.
     *
     * Args:
     *     lab
     *         Lab settings as currently set in the menu.
     *     world
     *         World settings as currently set in the menu.
     *     preview
     *         The preview.* settings (menu.properties).
     *     scene
     *         The recorded mouth and terrain.
     *     onPicture
     *         Receives the finished picture.
     *     stop
     *         True when the result is no longer wanted.
     *
     * Returns:
     *     The finished picture, or null when stopped before it was ready.
     *
     * Side effects:
     *     Calls onPicture.
     *
     * Raises:
     *     IllegalArgumentException
     *         When a needed setting is missing or invalid.
     */
    public static Picture renderScene(
            DeltaSettings lab,
            DeltaSettings world,
            DeltaSettings preview,
            PreviewScene scene,
            java.util.function.Consumer<Picture> onPicture,
            java.util.function.BooleanSupplier stop
    ) {
        long started = System.nanoTime();
        double riverWidth = sceneRiverWidth(world, scene);
        DeltaSettings scaled = RiverScaling.scaledToRiver(lab, world, riverWidth);
        RiverMouth mouth = withWidth(scene.mouth(), riverWidth);
        long seed = DeltaSeed.of(scene.worldSeed(), mouth.position());

        DeltaGenerator.Result result = new DeltaGenerator(scaled).generate(
                seed,
                attempt -> { },
                stop);

        if (result == null || stop.getAsBoolean()) {
            return null;
        }

        DeltaRaster raster = new DeltaPlacement(world, scene.terrain()).place(result.map(), mouth);

        if (stop.getAsBoolean()) {
            return null;
        }

        int size = preview.integer("preview.size");
        int[] window = placedWindow(raster, scene.terrain(), preview);
        int[] pixels = drawPlaced(raster, scene.terrain(), world.integer("world.sea_level"), preview, size, window);
        long millis = (System.nanoTime() - started) / 1_000_000;
        Picture done = new Picture(size, pixels, riverWidth, window[2], result.report().passed(), millis, false, result.attempt());
        onPicture.accept(done);

        return done;
    }

    /**
     * The recorded river's width under the current river size setting.
     *
     * Args:
     *     world
     *         World settings.
     *     scene
     *         The recording.
     *
     * Returns:
     *     Width in blocks.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public static double sceneRiverWidth(
            DeltaSettings world,
            PreviewScene scene
    ) {
        double now = world.num("rivers.size_multiplier");

        return scene.mouth().width() * now / scene.riverMultiplier();
    }

    /**
     * A copy of a mouth with another river width.
     *
     * Args:
     *     mouth
     *         The mouth.
     *     width
     *         New width.
     *
     * Returns:
     *     The copy.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static RiverMouth withWidth(
            RiverMouth mouth,
            double width
    ) {
        return new RiverMouth(mouth.position(), mouth.riverDirection(), mouth.seaDirection(), width,
                mouth.centerLine(), mouth.coast());
    }

    /**
     * The square of the world to draw: the placed delta's box with preview.zoom_margin around
     * it (zoom = delta), or the whole recorded square (zoom = whole).
     *
     * Args:
     *     raster
     *         The placed delta.
     *     terrain
     *         The recorded terrain.
     *     preview
     *         The preview.* settings.
     *
     * Returns:
     *     {west x, north z, side} in blocks.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    static int[] placedWindow(
            DeltaRaster raster,
            RecordedTerrain terrain,
            DeltaSettings preview
    ) {
        if (preview.text("preview.zoom").trim().equals("whole")) {
            return new int[] {terrain.minX(), terrain.minZ(), terrain.span()};
        }

        int[] box = coreBox(raster);
        int width = box[2] - box[0] + 1;
        int depth = box[3] - box[1] + 1;
        int side = (int) Math.ceil(Math.max(width, depth) * (1 + 2 * preview.num("preview.zoom_margin")));
        int centreX = (box[0] + box[2]) / 2;
        int centreZ = (box[1] + box[3]) / 2;

        return new int[] {centreX - side / 2, centreZ - side / 2, side};
    }

    /**
     * Bounding box of the columns the delta fully takes over (weight at least one half), not
     * its fade ring and valley around them.
     *
     * Args:
     *     raster
     *         The placed delta.
     *
     * Returns:
     *     {min x, min z, max x, max z} in blocks (the whole raster box when nothing qualifies).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    static int[] coreBox(
            DeltaRaster raster
    ) {
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;

        for (int z = raster.minZ(); z < raster.minZ() + raster.depth(); z += 2) {
            for (int x = raster.minX(); x < raster.minX() + raster.width(); x += 2) {
                int index = raster.indexOf(x, z);

                if (index >= 0 && raster.weight(index) >= 0.5f) {
                    minX = Math.min(minX, x);
                    minZ = Math.min(minZ, z);
                    maxX = Math.max(maxX, x);
                    maxZ = Math.max(maxZ, z);
                }
            }
        }

        if (maxX < minX) {
            return new int[] {raster.minX(), raster.minZ(), raster.minX() + raster.width() - 1, raster.minZ() + raster.depth() - 1};
        }

        return new int[] {minX, minZ, maxX, maxZ};
    }

    /**
     * Draw a placed delta and the recorded land and sea around it, from above.
     *
     * Args:
     *     raster
     *         The placed delta.
     *     terrain
     *         The recorded terrain.
     *     seaLevel
     *         world.sea_level.
     *     preview
     *         The preview.* settings (colours).
     *     size
     *         Picture side in pixels.
     *     window
     *         {west x, north z, side} in blocks.
     *
     * Returns:
     *     Pixels, row by row.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When a colour setting is missing or malformed.
     */
    static int[] drawPlaced(
            DeltaRaster raster,
            RecordedTerrain terrain,
            int seaLevel,
            DeltaSettings preview,
            int size,
            int[] window
    ) {
        Palette palette = Palette.from(preview);
        int[] pixels = new int[size * size];
        double blocksPerPixel = (double) window[2] / size;

        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                int x = window[0] + (int) Math.floor(px * blocksPerPixel);
                int z = window[1] + (int) Math.floor(py * blocksPerPixel);

                pixels[py * size + px] = placedColumn(raster, terrain, seaLevel, palette, x, z);
            }
        }

        return pixels;
    }

    /**
     * Colour of one world column: the delta where it takes over, else the recorded ground.
     *
     * Args:
     *     raster
     *         The placed delta.
     *     terrain
     *         The recorded terrain.
     *     seaLevel
     *         world.sea_level (water surface one block below).
     *     palette
     *         Colours.
     *     x
     *         Block x.
     *     z
     *         Block z.
     *
     * Returns:
     *     0xAARRGGBB.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static int placedColumn(
            DeltaRaster raster,
            RecordedTerrain terrain,
            int seaLevel,
            Palette palette,
            int x,
            int z
    ) {
        int index = raster.indexOf(x, z);
        int water = seaLevel - 1;

        if (index < 0 || raster.blend(index) <= 0) {
            int ground = terrain.groundHeight(x, z);

            if (ground < water) {
                return blend(palette.seaShallow(), palette.seaDeep(), Math.min(1, (water - ground) / palette.deepAt()));
            }

            return palette.landPlain();
        }

        double top = raster.top(index);
        double depth = Math.min(1, Math.max(0, (water - top) / palette.deepAt()));
        byte kind = raster.kind(index);
        byte surface = raster.surface(index);

        if (kind == 2) {
            return blend(palette.seaShallow(), palette.seaDeep(), depth);
        }

        if (kind == 1) {
            return surface == TerrainMap.POND ? palette.pond() : blend(palette.channelShallow(), palette.channelDeep(), depth);
        }

        int plant = raster.weight(index) >= 0.99 ? palette.plant(raster.vegetation(index)) : 0;

        if (plant != 0) {
            return plant;
        }

        if (surface == TerrainMap.SAND) {
            return palette.sand();
        }

        if (surface == TerrainMap.MARSH) {
            return palette.marsh();
        }

        if (surface < 0) {
            return palette.landPlain();
        }

        double rise = Math.min(1, Math.max(0, (top - water) / palette.highAt()));

        return blend(palette.grassLow(), palette.grassHigh(), rise);
    }

    /**
     * Turn a planner result into a picture.
     *
     * Args:
     *     result
     *         The planner result.
     *     preview
     *         The preview.* settings.
     *     riverWidth
     *         The sample river's width.
     *     started
     *         System.nanoTime() when work began.
     *     draft
     *         Whether this is the quick first attempt.
     *
     * Returns:
     *     The picture.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When a colour setting is missing or malformed.
     */
    private static Picture picture(
            DeltaGenerator.Result result,
            DeltaSettings preview,
            double riverWidth,
            long started,
            boolean draft
    ) {
        int size = preview.integer("preview.size");
        int[] pixels = draw(result.map(), preview, size);
        long millis = (System.nanoTime() - started) / 1_000_000;
        int blocksWide = Math.max(result.map().width, result.map().depth);

        return new Picture(size, pixels, riverWidth, blocksWide, result.report().passed(), millis, draft, result.attempt());
    }

    /**
     * The sample river's width: Lithosphere's typical river times the river size multiplier.
     *
     * Args:
     *     world
     *         World settings.
     *     preview
     *         The preview.* settings.
     *
     * Returns:
     *     Width in blocks.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When a needed setting is missing.
     */
    public static double sampleRiverWidth(
            DeltaSettings world,
            DeltaSettings preview
    ) {
        double base = preview.num("preview.river_width_at_1x");
        double multiplier = world.num("rivers.size_multiplier");

        return base * multiplier;
    }

    /**
     * Draw a planned map into a square picture (the map is fitted and centred).
     *
     * Args:
     *     map
     *         The planned delta.
     *     preview
     *         The preview.* settings (colours).
     *     size
     *         Picture side in pixels.
     *
     * Returns:
     *     Pixels, row by row.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When a colour setting is missing or malformed.
     */
    static int[] draw(
            TerrainMap map,
            DeltaSettings preview,
            int size
    ) {
        Palette palette = Palette.from(preview);
        int[] pixels = new int[size * size];
        int[] window = window(map, preview);
        double blocksPerPixel = (double) window[2] / size;

        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                int x = window[0] + (int) Math.floor(px * blocksPerPixel);
                int z = window[1] + (int) Math.floor(py * blocksPerPixel);
                boolean inside = x >= 0 && z >= 0 && x < map.width && z < map.depth;

                pixels[py * size + px] = inside ? palette.column(map, z * map.width + x) : palette.outside;
            }
        }

        return pixels;
    }

    /**
     * The square part of the map to draw: the whole map (preview.zoom = whole), or the delta
     * and the coast around it with preview.zoom_margin extra on each side (preview.zoom = delta).
     *
     * Args:
     *     map
     *         The planned delta.
     *     preview
     *         The preview.* settings.
     *
     * Returns:
     *     {left x, top z, side} in map columns (may reach outside the map).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When preview.zoom is neither delta nor whole.
     */
    static int[] window(
            TerrainMap map,
            DeltaSettings preview
    ) {
        String zoom = preview.text("preview.zoom").trim();

        if (!zoom.equals("delta") && !zoom.equals("whole")) {
            throw new IllegalArgumentException("preview.zoom must be delta or whole, not " + zoom);
        }

        int[] box = zoom.equals("delta") ? deltaBox(map) : null;

        if (box == null) {
            int span = Math.max(map.width, map.depth);

            return new int[] {(map.width - span) / 2, (map.depth - span) / 2, span};
        }

        int width = box[2] - box[0] + 1;
        int depth = box[3] - box[1] + 1;
        int side = (int) Math.ceil(Math.max(width, depth) * (1 + 2 * preview.num("preview.zoom_margin")));
        int centreX = (box[0] + box[2]) / 2;
        int centreZ = (box[1] + box[3]) / 2;

        return new int[] {centreX - side / 2, centreZ - side / 2, side};
    }

    /**
     * Bounding box of the delta's own columns (delta land, bars and their water).
     *
     * Args:
     *     map
     *         The planned delta.
     *
     * Returns:
     *     {min x, min z, max x, max z}, or null when the map has no delta columns.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    static int[] deltaBox(
            TerrainMap map
    ) {
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = -1;
        int maxZ = -1;

        for (int z = 0; z < map.depth; z++) {
            for (int x = 0; x < map.width; x++) {
                byte region = map.region[z * map.width + x];

                if (region == TerrainMap.REGION_DELTA || region == TerrainMap.REGION_BAR) {
                    minX = Math.min(minX, x);
                    minZ = Math.min(minZ, z);
                    maxX = Math.max(maxX, x);
                    maxZ = Math.max(maxZ, z);
                }
            }
        }

        return maxX < 0 ? null : new int[] {minX, minZ, maxX, maxZ};
    }

    /**
     * The preview colours, read once per picture.
     *
     * Args:
     *     (record components) the colours as 0xAARRGGBB, plus the depth/height ranges used
     *     for shading.
     */
    record Palette(
            int seaShallow,
            int seaDeep,
            int channelShallow,
            int channelDeep,
            int pond,
            int sand,
            int grassLow,
            int grassHigh,
            int marsh,
            int tree,
            int bush,
            int reed,
            int flower,
            int lily,
            int outside,
            int landPlain,
            boolean plainLand,
            double deepAt,
            double highAt
    ) {

        /**
         * Read the palette from the preview.* settings.
         *
         * Args:
         *     preview
         *         The preview settings.
         *
         * Returns:
         *     The palette.
         *
         * Side effects:
         *     None
         *
         * Raises:
         *     IllegalArgumentException
         *         When a colour is missing or not #RRGGBB.
         */
        static Palette from(
                DeltaSettings preview
        ) {
            return new Palette(
                    color(preview, "sea_shallow"),
                    color(preview, "sea_deep"),
                    color(preview, "channel_shallow"),
                    color(preview, "channel_deep"),
                    color(preview, "pond"),
                    color(preview, "sand"),
                    color(preview, "grass_low"),
                    color(preview, "grass_high"),
                    color(preview, "marsh"),
                    color(preview, "tree"),
                    color(preview, "bush"),
                    color(preview, "reed"),
                    color(preview, "flower"),
                    color(preview, "lily"),
                    color(preview, "outside"),
                    color(preview, "land_plain"),
                    preview.flag("preview.plain_land"),
                    preview.num("preview.depth_full_shade"),
                    preview.num("preview.height_full_shade"));
        }

        /**
         * Colour of one map column.
         *
         * Args:
         *     map
         *         The planned delta.
         *     index
         *         Column index.
         *
         * Returns:
         *     0xAARRGGBB.
         *
         * Side effects:
         *     None
         *
         * Raises:
         *     None
         */
        int column(
                TerrainMap map,
                int index
        ) {
            byte surface = map.surface[index];
            boolean water = surface == TerrainMap.SEA || surface == TerrainMap.CHANNEL || surface == TerrainMap.POND;
            boolean originalLand = plainLand && !water && map.region[index] == TerrainMap.REGION_MAINLAND;

            if (originalLand) {
                return surface == TerrainMap.SAND ? sand : landPlain;
            }

            int plant = plant(map.vegetation[index]);

            if (plant != 0) {
                return plant;
            }

            int height = map.height[index];
            double depth = Math.min(1.0, Math.max(0.0, -height / deepAt));
            double rise = Math.min(1.0, Math.max(0.0, height / highAt));

            return switch (map.surface[index]) {
                case TerrainMap.SEA -> blend(seaShallow, seaDeep, depth);
                case TerrainMap.CHANNEL -> blend(channelShallow, channelDeep, depth);
                case TerrainMap.POND -> pond;
                case TerrainMap.SAND -> sand;
                case TerrainMap.MARSH -> marsh;
                default -> blend(grassLow, grassHigh, rise);
            };
        }

        /**
         * Colour of a plant on a column, or 0 when there is none.
         *
         * Args:
         *     kind
         *         TerrainMap.VEG_* code.
         *
         * Returns:
         *     0xAARRGGBB, or 0.
         *
         * Side effects:
         *     None
         *
         * Raises:
         *     None
         */
        int plant(
                byte kind
        ) {
            return switch (kind) {
                case TerrainMap.VEG_TREE -> tree;
                case TerrainMap.VEG_BUSH -> bush;
                case TerrainMap.VEG_REED -> reed;
                case TerrainMap.VEG_FLOWER -> flower;
                case TerrainMap.VEG_LILY -> lily;
                default -> 0;
            };
        }
    }

    /**
     * Read one colour setting (preview.color.<name> = #RRGGBB).
     *
     * Args:
     *     preview
     *         The preview settings.
     *     name
     *         Colour name.
     *
     * Returns:
     *     0xFFRRGGBB.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When the colour is missing or malformed.
     */
    public static int color(
            DeltaSettings preview,
            String name
    ) {
        String text = preview.text("preview.color." + name).trim();

        if (!text.matches("#[0-9a-fA-F]{6}")) {
            throw new IllegalArgumentException("preview.color." + name + " must be #RRGGBB, not " + text);
        }

        int rgb = Integer.parseInt(text.substring(1), 16);

        return 0xFF000000 | rgb;
    }

    /**
     * Blend two colours.
     *
     * Args:
     *     from
     *         Colour at share 0.
     *     to
     *         Colour at share 1.
     *     share
     *         0..1.
     *
     * Returns:
     *     The blended colour, fully opaque.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    static int blend(
            int from,
            int to,
            double share
    ) {
        int red = mix((from >> 16) & 255, (to >> 16) & 255, share);
        int green = mix((from >> 8) & 255, (to >> 8) & 255, share);
        int blue = mix(from & 255, to & 255, share);

        return 0xFF000000 | (red << 16) | (green << 8) | blue;
    }

    /**
     * Mix two channel values.
     *
     * Args:
     *     from
     *         Value at share 0.
     *     to
     *         Value at share 1.
     *     share
     *         0..1.
     *
     * Returns:
     *     The mixed value, 0..255.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static int mix(
            int from,
            int to,
            double share
    ) {
        return (int) Math.round(from + (to - from) * share);
    }
}

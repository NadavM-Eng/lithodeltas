package net.lithodeltas.mod;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import net.lithodeltas.delta.DeltaSettings;
import net.lithodeltas.delta.TerrainMap;
import net.lithodeltas.delta.ValueNoise;
import net.lithodeltas.world.DeltaRaster;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Gives the delta the lab's look after Minecraft has shaped the terrain:
 *     1. biomes: delta land takes the biome of the river's land upstream;
 *     2. surface: the lab's surfaces (grass, marsh, sand shores, channel and pond floors,
 *        sandy shelf) replace the beach biome's random patches;
 *     3. repair: holes cut under channels (caves, aquifer air) are filled and air below
 *        the water surface becomes water;
 *     4. plants: the lab's reeds, bushes, flowers, small trees and lily pads.
 * Blocks and amounts come from the paint.* settings.
 */
public final class DeltaPainter {

    private final DeltaWorld world;
    private final DeltaSettings settings;
    private final Map<String, BlockState> blocks = new HashMap<>();
    /** Set while the mod places its own delta trees (those are already thinned). */
    private static final ThreadLocal<Boolean> OWN_TREE = new ThreadLocal<>();
    private final ValueNoise patches;

    /**
     * Create a painter.
     *
     * Args:
     *     world
     *         The deltas of this world.
     *     settings
     *         World settings (paint.* keys).
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public DeltaPainter(
            DeltaWorld world,
            DeltaSettings settings
    ) {
        this.world = world;
        this.settings = settings;
        this.patches = new ValueNoise(settings.integer("paint.patch_seed"));
    }

    /**
     * Step 1: give delta land columns of a chunk the upstream land biome.
     *
     * Args:
     *     chunk
     *         The chunk (biomes already generated).
     *     source
     *         The world's biome source.
     *     sampler
     *         The climate sampler.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Changes the chunk's biomes near the surface of delta land.
     *
     * Raises:
     *     None
     */
    public void paintBiomes(
            ChunkAccess chunk,
            BiomeSource source,
            Climate.Sampler sampler
    ) {
        double threshold = settings.num("paint.biome_weight");
        int lowY = settings.integer("paint.biome_min_y") >> 2;
        int highY = settings.integer("paint.biome_max_y") >> 2;
        String waterMode = settings.text("paint.water_biome");

        world.useBiomeSource(source, sampler);

        chunk.fillBiomesFromNoise((quartX, quartY, quartZ, climate) -> {
            int section = chunk.getSectionIndex(quartY << 2);
            Holder<Biome> current = chunk.getSection(section).getNoiseBiome(quartX & 3, quartY & 3, quartZ & 3);

            if (quartY < lowY || quartY > highY) {
                return current;
            }

            DeltaWorld.Cell cell = world.cell((quartX << 2) + 2, (quartZ << 2) + 2);

            if (cell == null || cell.weight() < threshold) {
                return current;
            }

            if (cell.raster().isLand(cell.index()) || waterMode.equals("land")) {
                return world.landBiome(cell.raster(), source, sampler);
            }

            if (waterMode.equals("surrounding")) {
                return world.waterBiome(cell.raster(), cell.raster().kind(cell.index()) == 2, source, sampler);
            }

            return current;
        }, sampler);
    }

    /**
     * Columns of a chunk that a structure (shipwreck, ruin, village...) has placed pieces in,
     * widened by paint.structure_margin, so the delta's late repaint leaves them whole.
     *
     * Args:
     *     structures
     *         The world's structure manager.
     *     chunk
     *         The chunk.
     *
     * Returns:
     *     256 flags (x * 16 + z), true = leave alone.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public boolean[] structureColumns(
            net.minecraft.world.level.StructureManager structures,
            ChunkAccess chunk
    ) {
        boolean[] skip = new boolean[256];
        int margin = settings.integer("paint.structure_margin");
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();

        for (net.minecraft.world.level.levelgen.structure.StructureStart start
                : structures.startsForStructure(chunk.getPos(), structure -> true)) {
            for (net.minecraft.world.level.levelgen.structure.StructurePiece piece : start.getPieces()) {
                net.minecraft.world.level.levelgen.structure.BoundingBox box = piece.getBoundingBox();

                for (int localX = 0; localX < 16; localX++) {
                    for (int localZ = 0; localZ < 16; localZ++) {
                        int x = minX + localX;
                        int z = minZ + localZ;

                        if (x >= box.minX() - margin && x <= box.maxX() + margin
                                && z >= box.minZ() - margin && z <= box.maxZ() + margin) {
                            skip[localX * 16 + localZ] = true;
                        }
                    }
                }
            }
        }

        return skip;
    }

    /**
     * Step 2: paint the lab's surfaces on the delta.
     *
     * Args:
     *     chunk
     *         The chunk (surface rules already applied).
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Changes the top blocks of delta columns.
     *
     * Raises:
     *     None
     */
    public void paintSurface(
            ChunkAccess chunk
    ) {
        paintSurface(chunk, null);
    }

    /** Same as above; columns marked in skip (x * 16 + z, may be null) are left alone. */
    public void paintSurface(
            ChunkAccess chunk,
            boolean[] skip
    ) {
        debug("surface", chunk);

        double threshold = settings.num("paint.surface_weight");
        int depth = settings.integer("paint.soil_depth");
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        for (int localX = 0; localX < 16; localX++) {
            for (int localZ = 0; localZ < 16; localZ++) {
                int x = chunk.getPos().getMinBlockX() + localX;
                int z = chunk.getPos().getMinBlockZ() + localZ;
                DeltaWorld.Cell cell = world.cell(x, z);

                if (skip != null && skip[localX * 16 + localZ]) {
                    continue;
                }

                if (cell == null) {
                    continue;
                }

                byte surface = cell.raster().surface(cell.index());
                boolean shoreSand = surface == TerrainMap.SAND && cell.weight() >= settings.num("paint.shore_weight");

                if (cell.weight() < threshold && !shoreSand) {
                    continue;
                }

                if (surface < 0) {
                    continue;
                }

                int top = Math.max(chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, localX, localZ) - 1,
                        (int) Math.ceil(cell.raster().top(cell.index())) + settings.integer("paint.scan_above"));
                pos.set(x, top, z);

                while (top > chunk.getMinY() && (isCover(chunk.getBlockState(pos)) || chunk.getBlockState(pos).isAir()
                        || !chunk.getBlockState(pos).getFluidState().isEmpty())) {
                    top--;
                    pos.set(x, top, z);
                }

                BlockState topBlock = topBlock(surface, x, z, palette(cell));

                if (settings.flag("world.debug_log") && localX == 8 && localZ == 8) {
                    System.out.println("[lithodeltas-debug] paint " + x + " " + z + " top " + top + " was "
                            + chunk.getBlockState(pos.set(x, top, z)) + " -> " + topBlock + " surface " + surface);
                }
                BlockState soil = soilBlock(surface, x, z, palette(cell));

                for (int y = top; y > top - depth; y--) {
                    pos.set(x, y, z);

                    if (chunk.getBlockState(pos).getFluidState().isEmpty() && !chunk.getBlockState(pos).isAir()) {
                        chunk.setBlockState(pos, y == top ? topBlock : soil);
                    }
                }
            }
        }
    }

    /**
     * Hold delta land to its planned height after the biome features ran: ground or water
     * other mods put above the planned surface (Streams Reflowing streams and their ragged
     * banks cut through deltas and left 1-block lumps, 2026-11-03) is removed, holes down to
     * the planned surface are filled, and plants left floating are removed.
     *
     * Args:
     *     level
     *         The generation region.
     *     chunk
     *         The chunk being decorated.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Places and removes blocks.
     *
     * Raises:
     *     None
     */
    public void flattenLand(
            WorldGenLevel level,
            ChunkAccess chunk
    ) {
        flattenLand(level, chunk, null);
    }

    /** Same as above; columns marked in skip (x * 16 + z, may be null) are left alone. */
    public void flattenLand(
            WorldGenLevel level,
            ChunkAccess chunk,
            boolean[] skip
    ) {
        double threshold = settings.num("paint.flatten_weight");
        int above = settings.integer("paint.flatten_above");
        int below = settings.integer("paint.flatten_below");
        BlockState air = block("paint.air");
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos under = new BlockPos.MutableBlockPos();

        for (int localX = 0; localX < 16; localX++) {
            for (int localZ = 0; localZ < 16; localZ++) {
                int x = chunk.getPos().getMinBlockX() + localX;
                int z = chunk.getPos().getMinBlockZ() + localZ;
                DeltaWorld.Cell cell = world.cell(x, z);

                if (skip != null && skip[localX * 16 + localZ]) {
                    continue;
                }

                if (cell == null || cell.weight() < threshold || !cell.raster().isLand(cell.index())) {
                    continue;
                }

                byte surface = cell.raster().surface(cell.index());

                if (surface < 0) {
                    continue;
                }

                int planned = Math.round(cell.raster().top(cell.index()));
                BlockState soil = soilBlock(surface, x, z, palette(cell));

                for (int y = planned + 1; y <= planned + above; y++) {
                    BlockState here = level.getBlockState(pos.set(x, y, z));
                    boolean ground = !here.isAir() && !isCover(here);

                    if (ground || !here.getFluidState().isEmpty()) {
                        level.setBlock(pos, air, 2);
                    }
                }

                for (int y = planned - below; y <= planned; y++) {
                    BlockState here = level.getBlockState(pos.set(x, y, z));

                    if (here.isAir() || !here.getFluidState().isEmpty() || isCover(here)) {
                        level.setBlock(pos, soil, 2);
                    }
                }

                for (int y = planned + 1; y <= planned + above + 1; y++) {
                    BlockState here = level.getBlockState(pos.set(x, y, z));
                    BlockState support = level.getBlockState(under.set(x, y - 1, z));
                    boolean floating = here.canBeReplaced() && !here.isAir() && here.getFluidState().isEmpty()
                            && support.isAir();

                    if (floating) {
                        level.setBlock(pos, air, 2);
                    }
                }
            }
        }
    }

    /**
     * Step 3: fill holes under delta water and put water in air below the water surface.
     *
     * Args:
     *     level
     *         The generation region.
     *     chunk
     *         The chunk being decorated.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Places stone/soil and water blocks.
     *
     * Raises:
     *     None
     */
    public void repair(
            WorldGenLevel level,
            ChunkAccess chunk
    ) {
        double threshold = settings.num("paint.repair_weight");
        int waterTop = settings.integer("placement.water_top_y");
        int fillDepth = settings.integer("paint.repair_depth");
        BlockState water = block("paint.water");
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        for (int localX = 0; localX < 16; localX++) {
            for (int localZ = 0; localZ < 16; localZ++) {
                int x = chunk.getPos().getMinBlockX() + localX;
                int z = chunk.getPos().getMinBlockZ() + localZ;
                DeltaWorld.Cell cell = world.cell(x, z);

                if (cell == null || cell.weight() < threshold) {
                    continue;
                }

                byte surface = cell.raster().surface(cell.index());

                if (surface < 0) {
                    continue;
                }

                int floor = (int) Math.floor(cell.raster().top(cell.index()) + 0.5);
                BlockState fill = soilBlock(surface, x, z, palette(cell));

                for (int y = floor - fillDepth; y <= Math.min(floor, waterTop); y++) {
                    pos.set(x, y, z);
                    BlockState here = level.getBlockState(pos);

                    if (here.isAir() || !here.getFluidState().isEmpty()) {
                        level.setBlock(pos, fill, 2);
                    }
                }

                for (int y = floor + 1; y <= waterTop; y++) {
                    pos.set(x, y, z);

                    if (level.getBlockState(pos).isAir()) {
                        level.setBlock(pos, water, 2);
                    }
                }
            }
        }
    }

    /**
     * Step 4: place the lab's plants on the delta.
     *
     * Args:
     *     level
     *         The generation region.
     *     chunk
     *         The chunk being decorated.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Places plant, leaf and log blocks.
     *
     * Raises:
     *     None
     */
    public void plant(
            WorldGenLevel level,
            ChunkAccess chunk
    ) {
        plant(level, chunk, null);
    }

    /** Same as above; columns marked in skip (x * 16 + z, may be null) are left alone. */
    public void plant(
            WorldGenLevel level,
            ChunkAccess chunk,
            boolean[] skip
    ) {
        debug("plants", chunk);

        double threshold = settings.num("paint.surface_weight");
        int waterTop = settings.integer("placement.water_top_y");
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        for (int localX = 0; localX < 16; localX++) {
            for (int localZ = 0; localZ < 16; localZ++) {
                int x = chunk.getPos().getMinBlockX() + localX;
                int z = chunk.getPos().getMinBlockZ() + localZ;
                DeltaWorld.Cell cell = world.cell(x, z);

                if (skip != null && skip[localX * 16 + localZ]) {
                    continue;
                }

                if (cell == null || cell.weight() < threshold) {
                    continue;
                }

                byte vegetation = cell.raster().vegetation(cell.index());

                if (vegetation == TerrainMap.VEG_NONE) {
                    continue;
                }

                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
                pos.set(x, top, z);
                BlockState ground = level.getBlockState(pos);

                if (vegetation == TerrainMap.VEG_LILY) {
                    boolean onWater = !ground.getFluidState().isEmpty() && top == waterTop;

                    if (onWater) {
                        level.setBlock(pos.set(x, top + 1, z), block("paint.lily_pad"), 2);
                    }

                    continue;
                }

                if (!ground.getFluidState().isEmpty() || ground.isAir()) {
                    continue;
                }

                if (vegetation == TerrainMap.VEG_TREE && !settings.flag("paint.own_trees")) {
                    placeBiomeTree(level, cell, x, top + 1, z);
                    continue;
                }

                placePlant(level, x, top + 1, z, vegetation, cell.raster().surface(cell.index()));
            }
        }
    }

    /**
     * Whether a tree the land biome's own decoration wants to grow at a spot may grow: on
     * delta land (weight at least paint.biome_tree_weight) only paint.biome_tree_keep of them
     * grow; dense-forest biomes would otherwise cover the whole delta.
     *
     * Args:
     *     x
     *         Tree x.
     *     z
     *         Tree z.
     *
     * Returns:
     *     True if the tree may grow.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public boolean allowsBiomeTree(
            int x,
            int z
    ) {
        if (Boolean.TRUE.equals(OWN_TREE.get())) {
            return true;
        }

        DeltaWorld.Cell cell = world.cell(x, z);

        if (cell == null || cell.weight() < settings.num("paint.biome_tree_weight")) {
            return true;
        }

        return hash(x, z, 23) < settings.num("paint.biome_tree_keep");
    }

    /**
     * Grow one of the delta land biome's own trees (its tree features from the vegetation
     * step), so delta trees have the same shapes as the trees around it.
     *
     * Args:
     *     level
     *         The generation region.
     *     cell
     *         The delta cell (for the land biome).
     *     x
     *         Block x.
     *     y
     *         First air block y above the ground.
     *     z
     *         Block z.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Places a tree if the biome has tree features.
     *
     * Raises:
     *     None
     */
    private void placeBiomeTree(
            WorldGenLevel level,
            DeltaWorld.Cell cell,
            int x,
            int y,
            int z
    ) {
        net.minecraft.server.level.ServerChunkCache chunks = level.getLevel().getChunkSource();
        net.minecraft.world.level.chunk.ChunkGenerator generator = chunks.getGenerator();
        Holder<Biome> biome = world.landBiome(cell.raster(), generator.getBiomeSource(), chunks.randomState().sampler());
        java.util.List<net.minecraft.world.level.levelgen.feature.ConfiguredFeature<?, ?>> trees = world.treesOf(biome);

        if (trees.isEmpty()) {
            if (settings.flag("world.debug_log")) {
                System.out.println("[lithodeltas-debug] tree " + x + " " + z + " biome has no trees: " + biome);
            }

            return;
        }

        if (biome.is(world.tag("world.dense_tree_tag")) && hash(x, z, 17) >= settings.num("world.dense_tree_keep")) {
            return;
        }

        net.minecraft.world.level.levelgen.feature.ConfiguredFeature<?, ?> tree =
                trees.get(Math.min(trees.size() - 1, (int) (hash(x, z, 13) * trees.size())));
        net.minecraft.util.RandomSource random = net.minecraft.util.RandomSource.create(
                (long) x * 341873128712L ^ (long) z * 132897987541L);
        boolean placed;

        OWN_TREE.set(Boolean.TRUE);

        try {
            placed = tree.place(level, generator, random, new BlockPos(x, y, z));
        } finally {
            OWN_TREE.remove();
        }

        if (settings.flag("world.debug_log")) {
            System.out.println("[lithodeltas-debug] tree " + x + " " + z + " placed " + placed + " of " + trees.size());
        }
    }

    /**
     * Place one plant on top of a ground block.
     *
     * Args:
     *     level
     *         The generation region.
     *     x
     *         Block x.
     *     y
     *         First air block y above the ground.
     *     z
     *         Block z.
     *     vegetation
     *         Lab vegetation code.
     *     surface
     *         Lab surface code (marsh gets marsh plants).
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Places blocks.
     *
     * Raises:
     *     None
     */
    private void placePlant(
            WorldGenLevel level,
            int x,
            int y,
            int z,
            byte vegetation,
            byte surface
    ) {
        boolean marsh = surface == TerrainMap.MARSH;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        if (vegetation == TerrainMap.VEG_REED) {
            level.setBlock(pos.set(x, y, z), block("paint.reed_lower"), 2);
            level.setBlock(pos.set(x, y + 1, z), block("paint.reed_upper"), 2);

            return;
        }

        if (vegetation == TerrainMap.VEG_FLOWER) {
            level.setBlock(pos.set(x, y, z), pick(marsh ? "paint.marsh_flowers" : "paint.flowers", x, z), 2);

            return;
        }

        if (vegetation == TerrainMap.VEG_BUSH) {
            BlockState leaves = pick(marsh ? "paint.marsh_bush_leaves" : "paint.bush_leaves", x, z);
            setIfAir(level, pos.set(x, y, z), leaves);

            for (int[] side : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                if (hash(x + side[0], z + side[1], 3) < settings.num("paint.bush_spread")) {
                    setIfAir(level, pos.set(x + side[0], y, z + side[1]), leaves);
                }
            }

            if (hash(x, z, 4) < settings.num("paint.bush_top")) {
                setIfAir(level, pos.set(x, y + 1, z), leaves);
            }

            return;
        }

        if (vegetation == TerrainMap.VEG_TREE && settings.flag("paint.own_trees")) {
            int height = settings.integer("paint.tree_height_min")
                    + (int) (hash(x, z, 5) * (settings.integer("paint.tree_height_max") - settings.integer("paint.tree_height_min") + 1));
            int radius = settings.integer("paint.tree_crown_radius");

            for (int dy = 0; dy < height; dy++) {
                level.setBlock(pos.set(x, y + dy, z), block("paint.tree_log"), 2);
            }

            for (int dy = height - 2; dy <= height; dy++) {
                int r = dy == height ? radius - 1 : radius;

                for (int dx = -r; dx <= r; dx++) {
                    for (int dz = -r; dz <= r; dz++) {
                        if (Math.abs(dx) == r && Math.abs(dz) == r) {
                            continue;
                        }

                        setIfAir(level, pos.set(x + dx, y + dy, z + dz), block("paint.tree_leaves"));
                    }
                }
            }
        }
    }

    /**
     * Whether a block is plant cover (trees, bushes, plants) rather than ground.
     *
     * Args:
     *     state
     *         The block.
     *
     * Returns:
     *     True for logs, leaves and replaceable plants.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static boolean isCover(
            BlockState state
    ) {
        return state.is(net.minecraft.tags.BlockTags.LOGS)
                || state.is(net.minecraft.tags.BlockTags.LEAVES)
                || (state.canBeReplaced() && state.getFluidState().isEmpty() && !state.isAir());
    }

    /**
     * Which block settings a delta uses: "paint.cold." for deltas inheriting a cold biome
     * (paint.cold_tag), else "paint.".
     *
     * Args:
     *     cell
     *         The delta cell.
     *
     * Returns:
     *     The settings prefix.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private String palette(
            DeltaWorld.Cell cell
    ) {
        return world.inheritsTag(cell.raster(), "paint.cold_tag") ? "paint.cold." : "paint.";
    }

    /**
     * A block setting key in a palette, falling back to the normal "paint." key when the
     * palette does not set it.
     *
     * Args:
     *     palette
     *         Settings prefix.
     *     name
     *         Key name after the prefix.
     *
     * Returns:
     *     The full key.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private String key(
            String palette,
            String name
    ) {
        return settings.has(palette + name) ? palette + name : "paint." + name;
    }

    /**
     * The top block for a lab surface.
     *
     * Args:
     *     surface
     *         Lab surface code.
     *     x
     *         Block x.
     *     z
     *         Block z.
     *     palette
     *         Settings prefix for the blocks ("paint." or "paint.cold.").
     *
     * Returns:
     *     The block.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private BlockState topBlock(
            byte surface,
            int x,
            int z,
            String palette
    ) {
        if (surface == TerrainMap.GRASS) {
            return block(key(palette, "grass"));
        }

        if (surface == TerrainMap.MARSH) {
            double mix = settings.num("paint.marsh_patchiness");
            double value = patch(x, z, "paint.marsh_patch_scale") * (1 - mix) + hash(x, z, 11) * mix;

            return pick(key(palette, "marsh_tops"), value);
        }

        if (surface == TerrainMap.SAND) {
            return block(key(palette, "sand"));
        }

        if (surface == TerrainMap.POND) {
            return block(key(palette, "pond_floor"));
        }

        if (surface == TerrainMap.CHANNEL) {
            return patch(x, z, "paint.floor_patch_scale") < settings.num("paint.channel_gravel_share")
                    ? block(key(palette, "channel_floor_alt")) : block(key(palette, "channel_floor"));
        }

        return block(key(palette, "sea_floor"));
    }

    /**
     * The block under the top block for a lab surface.
     *
     * Args:
     *     surface
     *         Lab surface code.
     *     x
     *         Block x.
     *     z
     *         Block z.
     *     palette
     *         Settings prefix for the blocks ("paint." or "paint.cold.").
     *
     * Returns:
     *     The block.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private BlockState soilBlock(
            byte surface,
            int x,
            int z,
            String palette
    ) {
        if (surface == TerrainMap.GRASS || surface == TerrainMap.MARSH) {
            return block(key(palette, "soil_grass"));
        }

        if (surface == TerrainMap.POND) {
            return block(key(palette, "pond_floor"));
        }

        return block(key(palette, "soil_sand"));
    }

    /**
     * Smooth patch noise in 0..1 (large patches, not block-by-block noise).
     *
     * Args:
     *     x
     *         Block x.
     *     z
     *         Block z.
     *     scaleKey
     *         Setting with the patch size in blocks.
     *
     * Returns:
     *     The value.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private double patch(
            int x,
            int z,
            String scaleKey
    ) {
        return patches.fbm2(x, z, settings.num(scaleKey), 2) * 0.5 + 0.5;
    }

    /**
     * Pick one block from a | separated list, the same way for the same position.
     *
     * Args:
     *     key
     *         Setting with the list.
     *     x
     *         Block x.
     *     z
     *         Block z.
     *     palette
     *         Settings prefix for the blocks ("paint." or "paint.cold.").
     *
     * Returns:
     *     The block.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private BlockState pick(
            String key,
            int x,
            int z
    ) {
        String[] options = settings.text(key).split("\\|");
        int choice = (int) (hash(x, z, 7) * options.length);

        return parse(options[Math.min(options.length - 1, choice)].trim());
    }

    /**
     * The block a setting names (cached).
     *
     * Args:
     *     key
     *         Setting with one block value, namespace:id[prop=value,...].
     *
     * Returns:
     *     The block state.
     *
     * Side effects:
     *     Caches the parsed block.
     *
     * Raises:
     *     IllegalArgumentException
     *         If the block or a property does not exist.
     */
    private BlockState block(
            String key
    ) {
        return parse(settings.text(key).trim());
    }

    /**
     * Parse namespace:id[prop=value,...] into a block state (cached).
     *
     * Args:
     *     text
     *         The block value.
     *
     * Returns:
     *     The block state.
     *
     * Side effects:
     *     Caches the result.
     *
     * Raises:
     *     IllegalArgumentException
     *         If the block or a property does not exist.
     */
    private BlockState parse(
            String text
    ) {
        synchronized (blocks) {
            BlockState cached = blocks.get(text);

            if (cached != null) {
                return cached;
            }
        }

        int bracket = text.indexOf('[');
        String id = bracket < 0 ? text : text.substring(0, bracket);
        BlockState state = BuiltInRegistries.BLOCK.getValue(Identifier.parse(id)).defaultBlockState();

        if (bracket >= 0) {
            for (String pair : text.substring(bracket + 1, text.length() - 1).split(",")) {
                String[] parts = pair.split("=");
                state = withProperty(state, parts[0].trim(), parts[1].trim());
            }
        }

        synchronized (blocks) {
            blocks.put(text, state);
        }

        return state;
    }

    /**
     * Set one property by name.
     *
     * Args:
     *     state
     *         The block state.
     *     name
     *         Property name.
     *     value
     *         Property value.
     *
     * Returns:
     *     The changed state.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         If the property or value does not exist.
     */
    private static <T extends Comparable<T>> BlockState withProperty(
            BlockState state,
            String name,
            String value
    ) {
        for (Property<?> property : state.getProperties()) {
            if (property.getName().equals(name)) {
                @SuppressWarnings("unchecked")
                Property<T> typed = (Property<T>) property;
                Optional<T> parsed = typed.getValue(value);

                if (parsed.isEmpty()) {
                    throw new IllegalArgumentException("lithodeltas: bad value " + value + " for " + name);
                }

                return state.setValue(typed, parsed.get());
            }
        }

        throw new IllegalArgumentException("lithodeltas: no property " + name + " on " + state);
    }

    /**
     * Place a block only where there is air.
     *
     * Args:
     *     level
     *         The generation region.
     *     pos
     *         Position.
     *     state
     *         Block to place.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May place a block.
     *
     * Raises:
     *     None
     */
    private static void setIfAir(
            WorldGenLevel level,
            BlockPos pos,
            BlockState state
    ) {
        if (level.getBlockState(pos).isAir()) {
            level.setBlock(pos, state, 2);
        }
    }

    /**
     * Pick one block from a | separated list by a value in 0..1.
     *
     * Args:
     *     key
     *         Setting with the list.
     *     value
     *         Value in 0..1 (0 = first block).
     *
     * Returns:
     *     The block.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private BlockState pick(
            String key,
            double value
    ) {
        String[] options = settings.text(key).split("\\|");
        int choice = (int) (Math.max(0, Math.min(0.999999, value)) * options.length);

        return parse(options[choice].trim());
    }

    /**
     * Log which painting steps run (only when world.debug_log is on; used by the headless tests).
     *
     * Args:
     *     step
     *         Step name.
     *     chunk
     *         The chunk.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes one line to standard output.
     *
     * Raises:
     *     None
     */
    private void debug(
            String step,
            ChunkAccess chunk
    ) {
        if (settings.flag("world.debug_log") && world.cell(chunk.getPos().getMiddleBlockX(), chunk.getPos().getMiddleBlockZ()) != null) {
            System.out.println("[lithodeltas-debug] " + step + " " + chunk.getPos());
        }
    }

    /**
     * A repeatable random number in 0..1 for a position.
     *
     * Args:
     *     x
     *         Block x.
     *     z
     *         Block z.
     *     salt
     *         Different salts give independent numbers.
     *
     * Returns:
     *     The number.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static double hash(
            int x,
            int z,
            int salt
    ) {
        long h = x * 341873128712L + z * 132897987541L + salt * 6971L;
        h = (h ^ (h >>> 31)) * 0x9E3779B97F4A7C15L;
        h ^= h >>> 29;

        return (h >>> 11) * 0x1.0p-53;
    }
}

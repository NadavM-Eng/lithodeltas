package net.lithodeltas.lab;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.lithodeltas.delta.DeltaGenerator;
import net.lithodeltas.delta.Rng;
import net.lithodeltas.delta.TerrainMap;
import net.lithodeltas.delta.ValueNoise;

/**
 * Exports a generated delta as a Minecraft data pack you can paste into a world.
 *
 * Output (inside the data pack folder):
 *     pack.mcmeta
 *     data/lithodeltas/structure/<name>/t_<i>_<j>.nbt   tiles of tile_size x tile_size columns
 *     data/lithodeltas/function/<name>/start.mcfunction  run this where the river mouth should be
 *     data/lithodeltas/function/<name>/place.mcfunction  (scheduled) places every tile
 *     data/lithodeltas/function/<name>/cleanup.mcfunction (scheduled) releases chunks
 *
 * Flow:
 *     1. Turn the block map into a 3D block grid (stone, soil, surface, water, air, plants,
 *        trees) using the palette. Water surface is at sea_level - 1, land is 1-2 above it.
 *     2. Rotate so the sea lies in the chosen direction (south, north, east or west).
 *     3. Cut the grid into tiles and write each as a structure file.
 *     4. Write functions: start loads the chunks and marks the spot, place puts the tiles
 *        relative to that spot a few seconds later, cleanup releases the chunks.
 */
public final class MinecraftExporter {

    /** What was written. */
    public record Report(
            String name,
            Path datapack,
            int tiles,
            long blocks,
            String command,
            int width,
            int length,
            int height
    ) {
    }

    private final BlockPalette palette;
    private final List<BlockPalette.State> states = new ArrayList<>();
    private final Map<BlockPalette.State, Integer> stateIds = new HashMap<>();

    private int sizeX;
    private int sizeY;
    private int sizeZ;
    private int[] grid;
    private ValueNoise floorNoise;

    /**
     * Create an exporter.
     *
     * Args:
     *     palette
     *         Blocks and export numbers.
     *
     * Returns:
     *     A new exporter.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public MinecraftExporter(
            BlockPalette palette
    ) {
        this.palette = palette;
    }

    /**
     * Export one result.
     *
     * Args:
     *     result
     *         The generated delta.
     *     name
     *         Export name (lowercase letters, digits and underscores).
     *     seaDirection
     *         "south", "north", "east" or "west": where the sea lies in the world.
     *     datapack
     *         Data pack folder to write into (created when missing).
     *
     * Returns:
     *     A report with the command to run in game.
     *
     * Side effects:
     *     Writes files into the data pack folder.
     *
     * Raises:
     *     IOException
     *         When files cannot be written.
     */
    public Report export(
            DeltaGenerator.Result result,
            String name,
            String seaDirection,
            Path datapack
    ) throws IOException {
        TerrainMap map = result.map();
        int seaLevel = (int) palette.num("export.sea_level");
        int waterTop = seaLevel - 1;
        int baseY = waterTop - (int) palette.num("export.depth_below_water");
        int topY = waterTop + (int) palette.num("export.height_above_water");

        int rotation = rotationSteps(seaDirection);
        int[] origin = buildGrid(map, baseY, topY, rotation, result.seed());

        writePackMeta(datapack);

        int tileSize = (int) palette.num("export.tile_size");
        int dataVersion = (int) palette.num("export.data_version");
        List<int[]> tiles = writeTiles(datapack, name, tileSize, dataVersion);
        long blocks = (long) sizeX * sizeY * sizeZ;

        writeFunctions(datapack, name, tiles, tileSize, origin, baseY);

        String command = "/function lithodeltas:" + name + "/start";

        return new Report(name, datapack, tiles.size(), blocks, command, sizeX, sizeZ, sizeY);
    }

    /**
     * Number of quarter turns for a sea direction (the lab map has the sea to the south).
     *
     * Args:
     *     direction
     *         "south", "west", "north" or "east".
     *
     * Returns:
     *     0 to 3 clockwise quarter turns (seen from above).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         For an unknown direction.
     */
    static int rotationSteps(
            String direction
    ) {
        return switch (direction.toLowerCase()) {
            case "south" -> 0;
            case "west" -> 1;
            case "north" -> 2;
            case "east" -> 3;
            default -> throw new IllegalArgumentException("Unknown sea direction: " + direction);
        };
    }

    /**
     * Rotate a horizontal position by quarter turns (clockwise seen from above:
     * south -> west -> north -> east).
     *
     * Args:
     *     x
     *         Block x.
     *     z
     *         Block z.
     *     steps
     *         Quarter turns, 0 to 3.
     *
     * Returns:
     *     {x, z} after rotation.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    static int[] rotate(
            int x,
            int z,
            int steps
    ) {
        int rx = x;
        int rz = z;

        for (int step = 0; step < steps; step++) {
            int turnedX = -rz;
            int turnedZ = rx;

            rx = turnedX;
            rz = turnedZ;
        }

        return new int[] {rx, rz};
    }

    /**
     * Fill the 3D block grid from the block map.
     *
     * Args:
     *     map
     *         The block map.
     *     baseY
     *         Lowest exported y.
     *     topY
     *         Highest exported y.
     *     rotation
     *         Quarter turns.
     *     seed
     *         Seed for block variety (alternate floors, plants).
     *
     * Returns:
     *     {x, z} of the grid's minimum corner relative to the coast origin (where the
     *     player stands), after rotation.
     *
     * Side effects:
     *     Sets grid, sizeX/Y/Z and the state list.
     *
     * Raises:
     *     None
     */
    private int[] buildGrid(
            TerrainMap map,
            int baseY,
            int topY,
            int rotation,
            long seed
    ) {
        int[] cornerA = rotate(map.minX, map.minZ, rotation);
        int[] cornerB = rotate(map.minX + map.width - 1, map.minZ + map.depth - 1, rotation);

        int minX = Math.min(cornerA[0], cornerB[0]);
        int minZ = Math.min(cornerA[1], cornerB[1]);

        sizeX = Math.abs(cornerB[0] - cornerA[0]) + 1;
        sizeZ = Math.abs(cornerB[1] - cornerA[1]) + 1;
        sizeY = topY - baseY + 1;
        grid = new int[sizeX * sizeY * sizeZ];

        int air = stateId(palette.block("block.air"));
        java.util.Arrays.fill(grid, air);

        Rng rng = Rng.derive(seed, 0xB10C5L);
        floorNoise = new ValueNoise(seed ^ 0xF100L);

        for (int row = 0; row < map.depth; row++) {
            for (int column = 0; column < map.width; column++) {
                int[] turned = rotate(map.minX + column, map.minZ + row, rotation);
                int gx = turned[0] - minX;
                int gz = turned[1] - minZ;

                fillColumn(map, map.index(column, row), gx, gz, baseY, rng);
            }
        }

        return new int[] {minX, minZ};
    }

    /**
     * Fill one column: stone, soil, surface, water and plants.
     *
     * Args:
     *     map
     *         The block map.
     *     cell
     *         Map cell index.
     *     gx
     *         Grid x.
     *     gz
     *         Grid z.
     *     baseY
     *         World y of grid layer 0.
     *     rng
     *         Random source for variety.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes blocks into the grid.
     *
     * Raises:
     *     None
     */
    private void fillColumn(
            TerrainMap map,
            int cell,
            int gx,
            int gz,
            int baseY,
            Rng rng
    ) {
        int waterTop = (int) palette.num("export.sea_level") - 1;
        byte surface = map.surface[cell];
        int height = map.height[cell];
        boolean water = map.isWater(cell);

        int landOffset = (int) palette.num("export.land_offset");
        int groundY = water ? waterTop + height : waterTop + Math.max(0, height + landOffset);
        int soilDepth = (int) palette.num("export.soil_depth");

        int stone = stateId(palette.block("block.stone"));

        for (int y = baseY; y < groundY - soilDepth; y++) {
            set(gx, y - baseY, gz, stone);
        }

        double worldX = map.worldX(cell % map.width);
        double worldZ = map.worldZ(cell / map.width);
        BlockPalette.State top = surfaceBlock(surface, rng, worldX, worldZ);
        BlockPalette.State soil = soilBlock(surface);

        for (int y = Math.max(baseY, groundY - soilDepth); y < groundY; y++) {
            set(gx, y - baseY, gz, stateId(soil));
        }

        set(gx, groundY - baseY, gz, stateId(top));

        if (water) {
            int waterId = stateId(palette.block("block.water"));

            for (int y = groundY + 1; y <= waterTop; y++) {
                set(gx, y - baseY, gz, waterId);
            }

            if (map.vegetation[cell] == TerrainMap.VEG_LILY) {
                set(gx, waterTop + 1 - baseY, gz, stateId(palette.block("plant.lily_pad")));
            }

            boolean deepEnough = waterTop - groundY >= 2;

            if (deepEnough && rng.nextDouble() < palette.num("chance.seagrass")) {
                set(gx, groundY + 1 - baseY, gz, stateId(palette.block("plant.seagrass")));
            }

            return;
        }

        addPlant(map, cell, surface, gx, gz, groundY + 1 - baseY, rng);
    }

    /**
     * Top block of a column.
     *
     * Args:
     *     surface
     *         Map surface code.
     *     rng
     *         Random source for alternate blocks.
     *     worldX
     *         Block x (for floor patches).
     *     worldZ
     *         Block z (for floor patches).
     *
     * Returns:
     *     The block state.
     *
     * Side effects:
     *     Advances rng.
     *
     * Raises:
     *     None
     */
    private BlockPalette.State surfaceBlock(
            byte surface,
            Rng rng,
            double worldX,
            double worldZ
    ) {
        double roll = rng.nextDouble();

        return switch (surface) {
            case TerrainMap.SEA -> floorPatch("block.sea_floors", worldX, worldZ);
            case TerrainMap.CHANNEL -> floorPatch("block.channel_floors", worldX, worldZ);
            case TerrainMap.POND -> floorPatch("block.pond_floors", worldX, worldZ);
            case TerrainMap.SAND -> palette.block("block.sand");
            case TerrainMap.MARSH -> roll < palette.num("chance.marsh_alt") ? palette.block("block.marsh_alt") : palette.block("block.marsh");
            default -> palette.block("block.grass");
        };
    }

    /**
     * Floor block chosen by smooth noise patches, so a river bed shows areas of sand, gravel,
     * clay, mud and dirt instead of one material or random speckles.
     *
     * Args:
     *     key
     *         Palette list key, for example "block.channel_floors".
     *     worldX
     *         Block x.
     *     worldZ
     *         Block z.
     *
     * Returns:
     *     The floor block.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When the key is missing.
     */
    private BlockPalette.State floorPatch(
            String key,
            double worldX,
            double worldZ
    ) {
        double scale = palette.num("floor.patch_scale");
        double noise = floorNoise.fbm2(worldX, worldZ, scale, 2) * 0.5 + 0.5;
        double stretched = Math.max(0, Math.min(0.999, (noise - 0.25) / 0.5));

        return palette.pick(key, stretched);
    }

    /**
     * Block under the top block.
     *
     * Args:
     *     surface
     *         Map surface code.
     *
     * Returns:
     *     The soil block (sandstone under sand-like tops so sand cannot fall).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private BlockPalette.State soilBlock(
            byte surface
    ) {
        boolean sandy = surface == TerrainMap.SEA
                || surface == TerrainMap.CHANNEL
                || surface == TerrainMap.SAND;

        return sandy ? palette.block("block.sand_base") : palette.block("block.dirt");
    }

    /**
     * Put a plant or tree on a land column.
     *
     * Args:
     *     map
     *         The block map.
     *     cell
     *         Map cell index.
     *     surface
     *         Map surface code.
     *     gx
     *         Grid x.
     *     gz
     *         Grid z.
     *     gy
     *         Grid y just above the ground.
     *     rng
     *         Random source.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes plant blocks into the grid.
     *
     * Raises:
     *     None
     */
    private void addPlant(
            TerrainMap map,
            int cell,
            byte surface,
            int gx,
            int gz,
            int gy,
            Rng rng
    ) {
        byte vegetation = map.vegetation[cell];

        if (vegetation == TerrainMap.VEG_TREE) {
            addTree(gx, gy, gz, rng);
            return;
        }

        boolean marsh = surface == TerrainMap.MARSH;

        if (vegetation == TerrainMap.VEG_BUSH) {
            addShrub(gx, gy, gz, marsh, rng);
            return;
        }

        if (vegetation == TerrainMap.VEG_FLOWER) {
            String key = marsh ? "plant.marsh_flowers" : "plant.flowers";
            set(gx, gy, gz, stateId(palette.pick(key, rng.nextDouble())));
            return;
        }

        if (vegetation == TerrainMap.VEG_REED) {
            set(gx, gy, gz, stateId(palette.block("plant.reed_lower")));
            set(gx, gy + 1, gz, stateId(palette.block("plant.reed_upper")));
            return;
        }

        if (surface != TerrainMap.GRASS && surface != TerrainMap.MARSH) {
            return;
        }

        double roll = rng.nextDouble();
        double grassChance = palette.num("chance.short_grass");
        double dryChance = palette.num("chance.dry_grass");

        if (roll < grassChance) {
            set(gx, gy, gz, stateId(palette.block("plant.short_grass")));
        } else if (roll < grassChance + dryChance) {
            set(gx, gy, gz, stateId(palette.block("plant.dry_grass")));
        }
    }

    /**
     * A real bush: a low mound of leaf blocks (1-2 high, about 3 wide), sometimes with a
     * short stem, instead of a flat plant.
     *
     * Args:
     *     gx
     *         Grid x of the bush center.
     *     gy
     *         Grid y just above the ground.
     *     gz
     *         Grid z of the bush center.
     *     marsh
     *         True on marsh ground (uses the marsh leaf list).
     *     rng
     *         Random source for shape and leaf type.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes leaf (and maybe log) blocks into the grid.
     *
     * Raises:
     *     None
     */
    private void addShrub(
            int gx,
            int gy,
            int gz,
            boolean marsh,
            Rng rng
    ) {
        String leafKey = marsh ? "shrub.marsh_leaves" : "shrub.leaves";
        int leaves = stateId(palette.pick(leafKey, rng.nextDouble()));
        double cornerChance = palette.num("shrub.corner_chance");
        double topChance = palette.num("shrub.top_chance");

        if (rng.nextDouble() < palette.num("shrub.stem_chance")) {
            set(gx, gy, gz, stateId(palette.block("shrub.stem")));
        } else {
            setIfAir(gx, gy, gz, leaves);
        }

        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                boolean center = dx == 0 && dz == 0;
                boolean corner = dx != 0 && dz != 0;

                if (center || (corner && rng.nextDouble() > cornerChance)) {
                    continue;
                }

                setIfAir(gx + dx, gy, gz + dz, leaves);
            }
        }

        setIfAir(gx, gy + 1, gz, leaves);

        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                boolean side = (dx == 0) != (dz == 0);

                if (side && rng.nextDouble() < topChance) {
                    setIfAir(gx + dx, gy + 1, gz + dz, leaves);
                }
            }
        }
    }

    /**
     * A small tree: a trunk and a rounded leaf crown.
     *
     * Args:
     *     gx
     *         Grid x of the trunk.
     *     gy
     *         Grid y of the trunk's lowest block.
     *     gz
     *         Grid z of the trunk.
     *     rng
     *         Random source for the trunk height.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes log and leaf blocks into the grid.
     *
     * Raises:
     *     None
     */
    private void addTree(
            int gx,
            int gy,
            int gz,
            Rng rng
    ) {
        int trunk = rng.rangeInt((int) palette.num("tree.height_min"), (int) palette.num("tree.height_max"));
        int radius = (int) palette.num("tree.crown_radius");
        int log = stateId(palette.block("tree.log"));
        int leaves = stateId(palette.block("tree.leaves"));
        int crownCenter = gy + trunk - 1;

        for (int dy = -1; dy <= 2; dy++) {
            int layerRadius = dy >= 1 ? radius - 1 : radius;

            for (int dx = -layerRadius; dx <= layerRadius; dx++) {
                for (int dz = -layerRadius; dz <= layerRadius; dz++) {
                    boolean corner = Math.abs(dx) == layerRadius && Math.abs(dz) == layerRadius;

                    if (corner && rng.nextDouble() < 0.6) {
                        continue;
                    }

                    setIfAir(gx + dx, crownCenter + dy, gz + dz, leaves);
                }
            }
        }

        for (int dy = 0; dy < trunk; dy++) {
            set(gx, gy + dy, gz, log);
        }
    }

    /**
     * Cut the grid into tiles and write each as a structure file.
     *
     * Args:
     *     datapack
     *         Data pack folder.
     *     name
     *         Export name.
     *     tileSize
     *         Tile width and length in blocks.
     *     dataVersion
     *         Minecraft data version written into each file.
     *
     * Returns:
     *     List of {tileX, tileZ, offsetX, offsetZ} for every tile written.
     *
     * Side effects:
     *     Writes .nbt files.
     *
     * Raises:
     *     IOException
     *         When files cannot be written.
     */
    private List<int[]> writeTiles(
            Path datapack,
            String name,
            int tileSize,
            int dataVersion
    ) throws IOException {
        Path folder = datapack.resolve("data/lithodeltas/structure").resolve(name);
        Files.createDirectories(folder);

        List<int[]> tiles = new ArrayList<>();

        for (int tileX = 0; tileX * tileSize < sizeX; tileX++) {
            for (int tileZ = 0; tileZ * tileSize < sizeZ; tileZ++) {
                int offsetX = tileX * tileSize;
                int offsetZ = tileZ * tileSize;
                int width = Math.min(tileSize, sizeX - offsetX);
                int length = Math.min(tileSize, sizeZ - offsetZ);

                byte[] bytes = NbtWriter.gzip(tileCompound(offsetX, offsetZ, width, length, dataVersion));
                Files.write(folder.resolve("t_" + tileX + "_" + tileZ + ".nbt"), bytes);

                tiles.add(new int[] {tileX, tileZ, offsetX, offsetZ});
            }
        }

        return tiles;
    }

    /**
     * Build the structure compound of one tile.
     *
     * Args:
     *     offsetX
     *         Tile start in grid x.
     *     offsetZ
     *         Tile start in grid z.
     *     width
     *         Tile size in x.
     *     length
     *         Tile size in z.
     *     dataVersion
     *         Minecraft data version.
     *
     * Returns:
     *     The compound contents (size, palette, blocks, entities, DataVersion).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private Map<String, Object> tileCompound(
            int offsetX,
            int offsetZ,
            int width,
            int length,
            int dataVersion
    ) {
        Map<Integer, Integer> localIds = new LinkedHashMap<>();
        List<Object> paletteList = new ArrayList<>();
        List<Object> blocks = new ArrayList<>();

        for (int y = 0; y < sizeY; y++) {
            for (int z = 0; z < length; z++) {
                for (int x = 0; x < width; x++) {
                    int global = grid[index(offsetX + x, y, offsetZ + z)];
                    Integer local = localIds.get(global);

                    if (local == null) {
                        local = paletteList.size();
                        localIds.put(global, local);
                        paletteList.add(stateCompound(states.get(global)));
                    }

                    Map<String, Object> block = new LinkedHashMap<>();
                    block.put("pos", new int[] {x, y, z});
                    block.put("state", local);
                    blocks.add(block);
                }
            }
        }

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("DataVersion", dataVersion);
        root.put("size", new int[] {width, sizeY, length});
        root.put("palette", paletteList);
        root.put("blocks", blocks);
        root.put("entities", new ArrayList<>());

        return root;
    }

    /**
     * NBT compound for a block state.
     *
     * Args:
     *     state
     *         The block state.
     *
     * Returns:
     *     {Name, Properties?}
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static Map<String, Object> stateCompound(
            BlockPalette.State state
    ) {
        Map<String, Object> compound = new LinkedHashMap<>();
        compound.put("Name", state.name());

        if (!state.properties().isEmpty()) {
            Map<String, Object> properties = new LinkedHashMap<>(state.properties());
            compound.put("Properties", properties);
        }

        return compound;
    }

    /**
     * Write the start, place and cleanup functions.
     *
     * Args:
     *     datapack
     *         Data pack folder.
     *     name
     *         Export name.
     *     tiles
     *         Tiles from {@link #writeTiles}.
     *     tileSize
     *         Tile size in blocks.
     *     origin
     *         Grid minimum corner relative to the player's position.
     *     baseY
     *         World y of the lowest exported layer.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes .mcfunction files.
     *
     * Raises:
     *     IOException
     *         When files cannot be written.
     */
    private void writeFunctions(
            Path datapack,
            String name,
            List<int[]> tiles,
            int tileSize,
            int[] origin,
            int baseY
    ) throws IOException {
        Path folder = datapack.resolve("data/lithodeltas/function").resolve(name);
        Files.createDirectories(folder);

        String anchor = "@e[type=minecraft:marker,tag=lithodeltas_anchor,limit=1]";
        int delay = (int) palette.num("export.place_delay_ticks");

        StringBuilder start = new StringBuilder();
        StringBuilder place = new StringBuilder();
        StringBuilder cleanup = new StringBuilder();

        start.append("# Delta export ").append(name).append(". Run where the river mouth (coast) should be.\n");
        start.append("kill @e[type=minecraft:marker,tag=lithodeltas_anchor]\n");
        start.append("summon minecraft:marker ~ ~ ~ {Tags:[\"lithodeltas_anchor\"]}\n");

        for (int[] tile : tiles) {
            int fromX = origin[0] + tile[2];
            int fromZ = origin[1] + tile[3];
            int toX = fromX + tileSize - 1;
            int toZ = fromZ + tileSize - 1;

            start.append("forceload add ~").append(fromX).append(" ~").append(fromZ)
                    .append(" ~").append(toX).append(" ~").append(toZ).append('\n');

            place.append("execute at ").append(anchor).append(" run place template lithodeltas:")
                    .append(name).append("/t_").append(tile[0]).append('_').append(tile[1])
                    .append(" ~").append(fromX).append(' ').append(baseY).append(" ~").append(fromZ).append('\n');

            cleanup.append("execute at ").append(anchor).append(" run forceload remove ~").append(fromX)
                    .append(" ~").append(fromZ).append(" ~").append(toX).append(" ~").append(toZ).append('\n');
        }

        start.append("tellraw @a {\"text\":\"Placing delta ").append(name).append(" in a moment...\",\"color\":\"aqua\"}\n");
        start.append("schedule function lithodeltas:").append(name).append("/place ").append(delay).append("t\n");

        place.append("tellraw @a {\"text\":\"Delta ").append(name).append(" placed.\",\"color\":\"green\"}\n");
        place.append("schedule function lithodeltas:").append(name).append("/cleanup ").append(delay).append("t\n");

        cleanup.append("kill @e[type=minecraft:marker,tag=lithodeltas_anchor]\n");

        Files.writeString(folder.resolve("start.mcfunction"), start.toString(), StandardCharsets.UTF_8);
        Files.writeString(folder.resolve("place.mcfunction"), place.toString(), StandardCharsets.UTF_8);
        Files.writeString(folder.resolve("cleanup.mcfunction"), cleanup.toString(), StandardCharsets.UTF_8);
    }

    /**
     * Write pack.mcmeta (accepts a wide range of pack formats, like Lithosphere's own pack).
     *
     * Args:
     *     datapack
     *         Data pack folder.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Creates the folder and writes pack.mcmeta.
     *
     * Raises:
     *     IOException
     *         When the file cannot be written.
     */
    private void writePackMeta(
            Path datapack
    ) throws IOException {
        Files.createDirectories(datapack);

        int format = (int) palette.num("export.pack_format");
        int minFormat = (int) palette.num("export.pack_min_format");
        int maxFormat = (int) palette.num("export.pack_max_format");

        String meta = "{\n"
                + "  \"pack\": {\n"
                + "    \"description\": \"Lithosphere's River & Deltas Addon - Delta Lab exports\",\n"
                + "    \"pack_format\": " + format + ",\n"
                + "    \"supported_formats\": [" + minFormat + ", " + maxFormat + "],\n"
                + "    \"min_format\": " + minFormat + ",\n"
                + "    \"max_format\": " + maxFormat + "\n"
                + "  }\n"
                + "}\n";

        Files.writeString(datapack.resolve("pack.mcmeta"), meta, StandardCharsets.UTF_8);
    }

    /**
     * Id of a block state in the global list (added when new).
     *
     * Args:
     *     state
     *         The block state.
     *
     * Returns:
     *     Its id.
     *
     * Side effects:
     *     May add to the state list.
     *
     * Raises:
     *     None
     */
    private int stateId(
            BlockPalette.State state
    ) {
        Integer id = stateIds.get(state);

        if (id == null) {
            id = states.size();
            states.add(state);
            stateIds.put(state, id);
        }

        return id;
    }

    /**
     * Grid array index.
     *
     * Args:
     *     x
     *         Grid x.
     *     y
     *         Grid y.
     *     z
     *         Grid z.
     *
     * Returns:
     *     Index into the grid.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private int index(
            int x,
            int y,
            int z
    ) {
        return (y * sizeZ + z) * sizeX + x;
    }

    /**
     * Set a grid block (ignored outside the grid).
     *
     * Args:
     *     x
     *         Grid x.
     *     y
     *         Grid y.
     *     z
     *         Grid z.
     *     id
     *         Block state id.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes into the grid.
     *
     * Raises:
     *     None
     */
    private void set(
            int x,
            int y,
            int z,
            int id
    ) {
        if (x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ) {
            return;
        }

        grid[index(x, y, z)] = id;
    }

    /**
     * Set a grid block only where it is still air (so leaves never replace logs or ground).
     *
     * Args:
     *     x
     *         Grid x.
     *     y
     *         Grid y.
     *     z
     *         Grid z.
     *     id
     *         Block state id.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May write into the grid.
     *
     * Raises:
     *     None
     */
    private void setIfAir(
            int x,
            int y,
            int z,
            int id
    ) {
        if (x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ) {
            return;
        }

        int air = stateIds.get(palette.block("block.air"));

        if (grid[index(x, y, z)] == air) {
            grid[index(x, y, z)] = id;
        }
    }
}

package net.lithodeltas.delta;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Turns a planned channel network into a block map: land, islands, marsh, shores and water.
 *
 * Flow:
 *     1. Original world: a wavy coastline, a stepped sandy shore (Lithosphere style),
 *        grass rising inland, and a sea floor that deepens offshore.
 *     2. Delta land: a lobe into the sea (narrow at the coast, wide further out) with gentle
 *        bays between river mouths, a low plain inland around the river, and natural levees
 *        along every channel. Levees fade out at the mouths so every outlet stays open.
 *     3. Delta land is kept low: at most island.max_height blocks above water. Islands
 *        near the mainland are drier (2 blocks); outer ones are mostly 1 block and marshy.
 *     4. The mainland around the delta and the upstream river slopes down to delta level.
 *     5. Channels are carved with a rounded bed (deep middle, shallow banks), then given
 *        riverbanks: land descends gradually to the water (no vertical walls).
 *     6. Sand shores where delta land meets the sea; a shallow shelf in front of the delta;
 *        offshore islands that follow the curve of the delta shore (sand rim; marsh or grass
 *        inside, matching the nearest delta land).
 *     7. Trees, bushes and flowers on grass; reeds, bushes and flowers in marsh; lily pads
 *        on marsh ponds; sandy beach patches along the delta's sea edge.
 */
public final class TerrainBuilder {

    private final DeltaSettings settings;
    private final ChannelNetwork network;
    private final DeltaShape shape;
    private final long seed;

    private final ValueNoise coastNoise;
    private final ValueNoise edgeNoise;
    private final ValueNoise heightNoise;
    private final ValueNoise marshNoise;
    private final ValueNoise pondNoise;
    private final ValueNoise barNoise;

    private TerrainMap map;
    private boolean[] deltaLand;
    private short[] baseHeight;

    /**
     * Create a builder.
     *
     * Args:
     *     settings
     *         Generator settings.
     *     network
     *         The planned channel network.
     *     seed
     *         Seed for terrain noise.
     *
     * Returns:
     *     A new builder.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public TerrainBuilder(
            DeltaSettings settings,
            ChannelNetwork network,
            long seed
    ) {
        this.settings = settings;
        this.network = network;
        this.shape = network.shape;
        this.seed = seed;

        this.coastNoise = new ValueNoise(seed ^ 0xC0A57L);
        this.edgeNoise = new ValueNoise(seed ^ 0xED6EL);
        this.heightNoise = new ValueNoise(seed ^ 0x4E16L);
        this.marshNoise = new ValueNoise(seed ^ 0x3A25L);
        this.pondNoise = new ValueNoise(seed ^ 0x9014DL);
        this.barNoise = new ValueNoise(seed ^ 0xBA25L);
    }

    /**
     * Build the full block map.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The finished map.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public TerrainMap build() {
        createMap();
        paintOriginalWorld();
        markDeltaLand();
        shapeDeltaLand();
        addMarsh();
        lowerSurroundings();
        carveChannels();
        shapeRiverbanks();
        finishShores();
        addIslands();
        addVegetation();

        return map;
    }

    /**
     * Allocate a map that covers every channel plus a margin.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Sets this.map.
     *
     * Raises:
     *     None
     */
    private void createMap() {
        double margin = settings.num("raster.margin");

        double minX = -shape.frontWidth() / 2.0;
        double maxX = shape.frontWidth() / 2.0;
        double minZ = network.apex.z();
        double maxZ = shape.reach();

        for (Channel channel : network.channels) {
            for (Vec2 point : channel.points) {
                minX = Math.min(minX, point.x());
                maxX = Math.max(maxX, point.x());
                minZ = Math.min(minZ, point.z());
                maxZ = Math.max(maxZ, point.z());
            }
        }

        int startX = (int) Math.floor(minX - margin);
        int startZ = (int) Math.floor(minZ - margin * 0.5);
        int endX = (int) Math.ceil(maxX + margin);
        int endZ = (int) Math.ceil(maxZ + margin);

        map = new TerrainMap(startX, startZ, endX - startX, endZ - startZ);
        deltaLand = new boolean[map.width * map.depth];
        baseHeight = new short[map.width * map.depth];
    }

    /**
     * Paint the world as it was before the delta: mainland, stepped shore, sea floor.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes surface, height and region of every cell; stores baseHeight.
     *
     * Raises:
     *     None
     */
    private void paintOriginalWorld() {
        double coastAmplitude = settings.num("coast.noise_amplitude");
        double coastScale = settings.num("coast.noise_scale");
        double beachWidth = settings.num("shore.beach_width");
        double stepLength = settings.num("shore.step_length");
        double landRise = settings.num("land.rise_per_block");
        double landMax = settings.num("land.max_height");
        double seaSlope = settings.num("sea.slope");
        double seaMax = settings.num("sea.max_depth");

        for (int column = 0; column < map.width; column++) {
            double x = map.worldX(column);
            double coastZ = coastNoise.fbm1(x, coastScale, 3) * coastAmplitude;

            for (int row = 0; row < map.depth; row++) {
                double z = map.worldZ(row);
                int index = map.index(column, row);
                double inland = coastZ - z;

                if (inland > 0) {
                    paintMainland(index, x, z, inland, beachWidth, stepLength, landRise, landMax);
                } else {
                    double offshore = -inland;
                    double floor = 1 + offshore * seaSlope + heightNoise.fbm2(x, z, 40, 2) * 1.5;

                    map.surface[index] = TerrainMap.SEA;
                    map.height[index] = (short) -Math.round(Math.min(seaMax, Math.max(1, floor)));
                }

                map.region[index] = TerrainMap.REGION_MAINLAND;
                baseHeight[index] = map.height[index];
            }
        }
    }

    /**
     * Paint one mainland column: stepped sand near the sea, grass further inland.
     *
     * Args:
     *     index
     *         Cell index.
     *     x
     *         Block x.
     *     z
     *         Block z.
     *     inland
     *         Distance from the original coastline in blocks.
     *     beachWidth
     *         Width of the sandy shore.
     *     stepLength
     *         Blocks per one-block step on the shore.
     *     landRise
     *         Height gained per block inland after the beach.
     *     landMax
     *         Highest mainland height in the map.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes surface and height of the cell.
     *
     * Raises:
     *     None
     */
    private void paintMainland(
            int index,
            double x,
            double z,
            double inland,
            double beachWidth,
            double stepLength,
            double landRise,
            double landMax
    ) {
        if (inland < beachWidth) {
            int step = 1 + (int) Math.floor(inland / stepLength);

            map.surface[index] = TerrainMap.SAND;
            map.height[index] = (short) Math.min(step, 3);
            return;
        }

        double beachTop = 1 + Math.floor(beachWidth / stepLength);
        double rolling = heightNoise.fbm2(x, z, 30, 3) * 1.5;
        double rise = (inland - beachWidth) * landRise;
        double value = Math.min(landMax, beachTop + rise + rolling);

        map.surface[index] = TerrainMap.GRASS;
        map.height[index] = (short) Math.max(1, Math.round(value));
    }

    /**
     * Mark which cells belong to the delta.
     *
     * Delta land is the union of:
     *     - the lobe (LobeShape): narrow at the coast, widening seaward, rounded front,
     *       with shallow natural bays dented into its edge between neighbouring river mouths,
     *     - a low delta plain inland around the river (the delta reshapes nearby land),
     *     - levees along every channel (so every channel has banks).
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Fills deltaLand.
     *
     * Raises:
     *     None
     */
    private void markDeltaLand() {
        LobeShape lobe = landLobe();
        double[] mouthAngles = mouthAngles();
        double edgeJitter = settings.num("delta.edge_noise");
        double edgeScale = settings.num("delta.edge_noise_scale");

        for (int row = 0; row < map.depth; row++) {
            double z = map.worldZ(row);

            for (int column = 0; column < map.width; column++) {
                double x = map.worldX(column);
                Vec2 local = new Vec2(x, z).rotate(-shape.fanAngle());

                double lobeInside = lobe.distanceInside(local) - bayDent(local, mouthAngles);
                double inside = Math.max(lobeInside, plainDistance(local));

                double jitter = edgeNoise.fbm2(x, z, edgeScale, 3) * edgeJitter;

                if (inside + jitter > 0) {
                    deltaLand[map.index(column, row)] = true;
                }
            }
        }

        stampLevees();
    }

    /**
     * The land lobe: the outlet lobe scaled by lobe.width_scale and lobe.reach_scale, so the
     * land body ends a little behind the river mouths.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The land lobe.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private LobeShape landLobe() {
        double halfWidth = shape.frontWidth() / 2.0 * settings.num("lobe.width_scale");
        double reach = shape.reach() * settings.num("lobe.reach_scale");

        return new LobeShape(settings, halfWidth, reach);
    }

    /**
     * How far inside the inland delta plain a point is.
     *
     * The plain is a half ellipse behind the coast, as wide as the lobe where it meets the
     * coast (times lobe.inland_width, and wider for deltas with more inland complexity),
     * reaching lobe.inland_reach of the way to the apex.
     *
     * Args:
     *     local
     *         Point in the fan's local frame.
     *
     * Returns:
     *     Approximate distance inside the plain in blocks (negative outside).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private double plainDistance(
            Vec2 local
    ) {
        if (local.z() > 0) {
            return -1e9;
        }

        double lobeHalfWidth = shape.frontWidth() / 2.0 * settings.num("lobe.width_scale");
        double coastHalfWidth = lobeHalfWidth * settings.num("lobe.coast_width");
        double widen = 1 + settings.num("lobe.inland_widen") * shape.inlandComplexity();
        double halfWidth = Math.max(1, coastHalfWidth * settings.num("lobe.inland_width") * widen);
        double depth = Math.max(1, shape.inland() * settings.num("lobe.inland_reach"));

        double across = local.x() / halfWidth;
        double back = local.z() / depth;
        double norm = Math.sqrt(across * across + back * back);

        return (1 - norm) * Math.min(halfWidth, depth);
    }

    /**
     * Directions (seen from the coast origin, local frame) of all river mouths, sorted.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Mouth angles in radians, left to right.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private double[] mouthAngles() {
        List<Double> angles = new ArrayList<>();

        for (Channel channel : network.channels) {
            if (channel.outlet) {
                Vec2 mouth = channel.points.get(channel.size() - 1 - channel.mouthPoints).rotate(-shape.fanAngle());
                angles.add(Math.atan2(mouth.x(), mouth.z()));
            }
        }

        double[] sorted = angles.stream().mapToDouble(Double::doubleValue).sorted().toArray();

        return sorted;
    }

    /**
     * How deep a bay dents the lobe edge at a point.
     *
     * Between two neighbouring mouths the edge is pulled inward with a smooth, wide profile
     * (deepest halfway between them, zero at the mouths), so the coast curves gently inward
     * instead of having a hole punched in it. Depth grows with the gap between the mouths,
     * is capped at bays.depth_max, and varies per bay with noise.
     *
     * Args:
     *     local
     *         Point in the local frame.
     *     mouths
     *         Sorted mouth angles from {@link #mouthAngles()}.
     *
     * Returns:
     *     Dent depth in blocks (0 when not between two mouths).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private double bayDent(
            Vec2 local,
            double[] mouths
    ) {
        if (local.z() < 0 || mouths.length < 2) {
            return 0;
        }

        double angle = Math.atan2(local.x(), local.z());
        double radius = local.length();

        for (int index = 0; index + 1 < mouths.length; index++) {
            double left = mouths[index];
            double right = mouths[index + 1];

            if (angle <= left || angle >= right) {
                continue;
            }

            double span = right - left;
            double position = (angle - left) / span;
            double gapBlocks = span * radius;

            double maxDepth = Math.min(settings.num("bays.depth_max"), gapBlocks * settings.num("bays.depth_ratio"));
            double profile = Math.pow(Math.sin(Math.PI * position), settings.num("bays.sharpness"));
            double variety = 0.6 + 0.8 * (edgeNoise.fbm1(index * 37.0 + left * 100, 1.0, 1) * 0.5 + 0.5);

            return maxDepth * profile * variety;
        }

        return 0;
    }

    /**
     * Raise natural levees along channels: a land strip on both banks that narrows to
     * nothing at the river mouths.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Adds cells to deltaLand.
     *
     * Raises:
     *     None
     */
    private void stampLevees() {
        double leveeWidth = settings.num("levee.width");
        double fadePoints = settings.num("levee.fade_points");

        for (Channel channel : network.channels) {
            if (channel.kind == Channel.Kind.CREEK) {
                continue;
            }

            int from = channel.kind == Channel.Kind.MAIN ? channel.deltaStartIndex : 0;
            int lastPoint = channel.size() - 1;

            for (int index = from; index <= lastPoint; index++) {
                double fade = 1.0;

                if (channel.outlet) {
                    double toEnd = lastPoint - index;
                    fade = CurveBuilder.smoothstep(channel.mouthPoints, channel.mouthPoints + fadePoints, toEnd);
                }

                Vec2 point = channel.points.get(index);
                double jitter = 1 + edgeNoise.fbm2(point.x(), point.z(), 25, 2) * 0.5;
                double radius = channel.width[index] / 2.0 + leveeWidth * fade * jitter;

                if (fade <= 0) {
                    continue;
                }

                stampDisc(point, radius);
            }
        }
    }

    /**
     * Mark all cells within a radius as delta land.
     *
     * Args:
     *     center
     *         Disc center.
     *     radius
     *         Disc radius in blocks.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Adds cells to deltaLand.
     *
     * Raises:
     *     None
     */
    private void stampDisc(
            Vec2 center,
            double radius
    ) {
        int firstColumn = (int) Math.floor(center.x() - radius) - map.minX;
        int lastColumn = (int) Math.ceil(center.x() + radius) - map.minX;
        int firstRow = (int) Math.floor(center.z() - radius) - map.minZ;
        int lastRow = (int) Math.ceil(center.z() + radius) - map.minZ;

        for (int row = firstRow; row <= lastRow; row++) {
            for (int column = firstColumn; column <= lastColumn; column++) {
                if (!map.inside(column, row)) {
                    continue;
                }

                double dx = map.worldX(column) - center.x();
                double dz = map.worldZ(row) - center.z();

                if (dx * dx + dz * dz <= radius * radius) {
                    deltaLand[map.index(column, row)] = true;
                }
            }
        }
    }

    /**
     * Give delta land its low height and surface.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes surface, height and region of delta land cells.
     *
     * Raises:
     *     None
     */
    private void shapeDeltaLand() {
        int maxHeight = settings.integer("island.max_height");
        double dryFraction = settings.num("island.dry_fraction");
        double highShare = settings.num("island.outer_high_share");

        for (int row = 0; row < map.depth; row++) {
            for (int column = 0; column < map.width; column++) {
                int index = map.index(column, row);

                if (!deltaLand[index]) {
                    continue;
                }

                double x = map.worldX(column);
                double z = map.worldZ(row);
                double seaward = seawardFraction(x, z);

                double noise = heightNoise.fbm2(x, z, 18, 2) * 0.5 + 0.5;
                boolean high = seaward < dryFraction || noise < highShare;
                int height = high ? maxHeight : Math.max(1, maxHeight - 1);

                // Delta land gets its own height everywhere, also on the old beach strip.
                // (Taking the lower of delta and original height left a 1-block dip along the
                // original coastline, seen in game on 2026-11-03.)

                map.surface[index] = TerrainMap.GRASS;
                map.height[index] = (short) Math.max(1, height);
                map.region[index] = TerrainMap.REGION_DELTA;
            }
        }
    }

    /**
     * Turn some outer delta land into marsh, with a few shallow ponds.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Changes surface/height of marsh and pond cells.
     *
     * Raises:
     *     None
     */
    private void addMarsh() {
        double amount = settings.num("marsh.amount");
        double start = settings.num("marsh.start");
        double full = settings.num("marsh.full");
        double scale = settings.num("marsh.noise_scale");
        double pondAmount = settings.num("marsh.pond_amount");

        for (int row = 0; row < map.depth; row++) {
            for (int column = 0; column < map.width; column++) {
                int index = map.index(column, row);

                if (!deltaLand[index]) {
                    continue;
                }

                double x = map.worldX(column);
                double z = map.worldZ(row);
                double ramp = CurveBuilder.smoothstep(start, full, seawardFraction(x, z));
                double patch = marshNoise.fbm2(x, z, scale, 3) * 0.5 + 0.5;

                if (patch < 1 - amount * ramp) {
                    continue;
                }

                map.surface[index] = TerrainMap.MARSH;
                map.height[index] = 1;

                double pond = pondNoise.fbm2(x, z, scale * settings.num("marsh.pond_scale"), 2) * 0.5 + 0.5;

                if (pond > 1 - pondAmount * 0.5) {
                    map.surface[index] = TerrainMap.POND;
                    map.height[index] = (short) -settings.integer("marsh.pond_depth");
                }
            }
        }
    }

    /**
     * Slope the mainland down toward the delta and the river, so delta land and water
     * never sit at the foot of a cliff.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Lowers mainland heights near the delta and river.
     *
     * Raises:
     *     None
     */
    private void lowerSurroundings() {
        boolean[] sources = new boolean[deltaLand.length];

        for (int index = 0; index < sources.length; index++) {
            sources[index] = deltaLand[index];
        }

        markChannelCells(sources);

        float[] distance = DistanceField.compute(sources, map.width, map.depth);
        int maxHeight = settings.integer("island.max_height");
        double rampLength = settings.num("land.ramp_length");

        for (int index = 0; index < distance.length; index++) {
            if (deltaLand[index] || map.surface[index] == TerrainMap.SEA) {
                continue;
            }

            double allowed = maxHeight + distance[index] / rampLength;

            if (map.height[index] > allowed) {
                map.height[index] = (short) Math.max(1, Math.floor(allowed));
            }
        }
    }

    /**
     * Mark every cell covered by a channel (without carving it).
     *
     * Args:
     *     marks
     *         Array to set true where a channel passes.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes into marks.
     *
     * Raises:
     *     None
     */
    private void markChannelCells(
            boolean[] marks
    ) {
        for (Channel channel : network.channels) {
            for (int index = 0; index < channel.size(); index++) {
                Vec2 point = channel.points.get(index);
                double radius = channel.width[index] / 2.0;

                forEachCellInDisc(point, radius, (cell, distance) -> marks[cell] = true);
            }
        }
    }

    /**
     * Carve every channel into the map with a rounded bed.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Sets channel cells to CHANNEL, sets their bottom height and channel id.
     *
     * Raises:
     *     None
     */
    private void carveChannels() {
        double bankShare = settings.num("channel.bank_depth_share");
        boolean[] carvedMarsh = new boolean[deltaLand.length];

        for (Channel channel : network.channels) {
            for (int index = 0; index < channel.size(); index++) {
                Vec2 point = channel.points.get(index);
                double radius = Math.max(settings.num("channel.min_carve_radius"), channel.width[index] / 2.0);
                double centerDepth = channel.depth[index];
                short id = (short) channel.id;

                forEachCellInDisc(point, radius, (cell, distance) -> {
                    double across = distance / radius;
                    double profile = 1 - (1 - bankShare) * across * across;
                    int cut = (int) Math.max(1, Math.round(centerDepth * profile));

                    boolean alreadyDeeper = map.surface[cell] == TerrainMap.CHANNEL && -map.height[cell] >= cut;

                    if (alreadyDeeper) {
                        return;
                    }

                    if (map.surface[cell] == TerrainMap.SEA && -map.height[cell] >= cut) {
                        return;
                    }

                    if (map.surface[cell] == TerrainMap.POND && -map.height[cell] >= cut) {
                        map.surface[cell] = TerrainMap.CHANNEL;
                        map.channelId[cell] = id;
                        carvedMarsh[cell] = true;
                        return;
                    }

                    boolean wasMarsh = map.surface[cell] == TerrainMap.MARSH
                            || map.surface[cell] == TerrainMap.POND;

                    if (wasMarsh) {
                        carvedMarsh[cell] = true;
                    }

                    map.surface[cell] = TerrainMap.CHANNEL;
                    map.height[cell] = (short) -cut;
                    map.channelId[cell] = id;
                });
            }
        }

        levelChannelsWithPonds(carvedMarsh);
    }

    /**
     * Lower shallow channel edges that sit higher than a neighbouring marsh pond, so a channel
     * crossing a marsh leaves no 1-block ridge between its water and the pond water
     * (in-game report 2026-11-03). Only channel cells carved out of marsh, or touching a pond,
     * are lowered.
     *
     * Args:
     *     carvedMarsh
     *         True for channel cells that were marsh or pond before carving.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Lowers some channel cell heights.
     *
     * Raises:
     *     None
     */
    private void levelChannelsWithPonds(
            boolean[] carvedMarsh
    ) {
        int[][] neighbours = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        boolean[] pondLevel = new boolean[deltaLand.length];
        java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();

        for (int index = 0; index < pondLevel.length; index++) {
            pondLevel[index] = map.surface[index] == TerrainMap.POND;

            if (pondLevel[index]) {
                queue.add(index);
            }
        }

        while (!queue.isEmpty()) {
            int index = queue.poll();
            int column = index % map.width;
            int row = index / map.width;

            for (int[] step : neighbours) {
                int nextColumn = column + step[0];
                int nextRow = row + step[1];
                boolean inside = nextColumn >= 0 && nextColumn < map.width
                        && nextRow >= 0 && nextRow < map.depth;

                if (!inside) {
                    continue;
                }

                int next = map.index(nextColumn, nextRow);
                boolean lowerable = map.surface[next] == TerrainMap.CHANNEL && !pondLevel[next];
                boolean marshOrPondSide = carvedMarsh[next] || map.surface[index] == TerrainMap.POND;

                if (lowerable && marshOrPondSide && map.height[index] < map.height[next]) {
                    map.height[next] = map.height[index];
                    pondLevel[next] = true;
                    queue.add(next);
                }
            }
        }
    }

    /**
     * Give every channel natural riverbanks instead of vertical walls.
     *
     * Land within bank.reach blocks of channel water is capped at
     * bank.edge_height + distance / bank.step_length, so it steps down gently to the water.
     * Surfaces are not changed (no sand or gravel strip; the user asked for only a gradual
     * descent on 2026-11-03).
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Lowers land heights near channels.
     *
     * Raises:
     *     None
     */
    private void shapeRiverbanks() {
        boolean[] channel = new boolean[deltaLand.length];

        for (int index = 0; index < channel.length; index++) {
            channel[index] = map.surface[index] == TerrainMap.CHANNEL;
        }

        float[] distance = DistanceField.compute(channel, map.width, map.depth);

        double reach = settings.num("bank.reach");
        double edgeHeight = settings.num("bank.edge_height");
        double stepLength = settings.num("bank.step_length");

        for (int index = 0; index < distance.length; index++) {
            if (map.isWater(index) || distance[index] > reach) {
                continue;
            }

            double allowed = edgeHeight + Math.floor((distance[index] - 1) / stepLength);

            if (map.height[index] > allowed) {
                map.height[index] = (short) Math.max(1, allowed);
            }
        }
    }

    /**
     * Sand shores where delta land meets the open sea, and a shallow shelf in front that slopes
     * down to the normal sea floor.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Changes surfaces/heights near the delta's sea edge and the sea floor nearby.
     *
     * Raises:
     *     None
     */
    private void finishShores() {
        boolean[] sea = new boolean[deltaLand.length];
        boolean[] land = new boolean[deltaLand.length];

        for (int index = 0; index < sea.length; index++) {
            sea[index] = map.surface[index] == TerrainMap.SEA;
            land[index] = !map.isWater(index);
        }

        float[] toSea = DistanceField.compute(sea, map.width, map.depth);
        float[] toLand = DistanceField.compute(land, map.width, map.depth);

        double sandWidth = settings.num("shore.delta_sand_width");
        double shelfStart = settings.num("sea.shelf_depth");
        double shelfSlope = settings.num("sea.shelf_slope");
        double shelfReach = settings.num("sea.shelf_reach");
        double outerSlope = settings.num("sea.shelf_outer_slope");

        for (int index = 0; index < sea.length; index++) {
            boolean isDeltaGround = deltaLand[index] && land[index];

            if (isDeltaGround && toSea[index] <= sandWidth) {
                map.surface[index] = TerrainMap.SAND;
                map.height[index] = 1;
            }

            if (isDeltaGround && isBeachPatch(index, toSea[index])) {
                map.surface[index] = TerrainMap.SAND;
                map.height[index] = 1;
                map.vegetation[index] = TerrainMap.VEG_NONE;
            }

            if (sea[index]) {
                double shelf = shelfStart + Math.min(toLand[index], shelfReach) * shelfSlope;

                if (toLand[index] > shelfReach) {
                    shelf += (toLand[index] - shelfReach) * outerSlope;
                }

                int shallower = (int) -Math.round(shelf);

                map.height[index] = (short) Math.max(map.height[index], Math.min(-1, shallower));
            }
        }
    }

    /**
     * Whether a delta cell near the sea belongs to a sandy beach patch.
     *
     * Beaches are noise patches along the delta's sea edge, reaching up to
     * shore.delta_beach_depth blocks inland (deepest in the middle of a patch), so the delta
     * coast alternates between sandy beaches and marsh/grass like a real delta front.
     *
     * Args:
     *     index
     *         Cell index.
     *     distanceToSea
     *         Distance from this cell to open sea, in blocks.
     *
     * Returns:
     *     True when the cell should be beach sand.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private boolean isBeachPatch(
            int index,
            double distanceToSea
    ) {
        double depth = settings.num("shore.delta_beach_depth");

        if (distanceToSea > depth) {
            return false;
        }

        double x = map.worldX(index % map.width);
        double z = map.worldZ(index / map.width);
        double patch = barNoise.fbm2(x + 911, z - 377, settings.num("shore.delta_beach_scale"), 2) * 0.5 + 0.5;
        double amount = settings.num("shore.delta_beach_amount");

        double strength = (patch - (1 - amount)) / Math.max(1e-6, amount);
        double reach = depth * Math.max(0, Math.min(1, strength * 2));

        return distanceToSea <= reach;
    }

    /**
     * Place offshore islands that follow the curve of the delta shore.
     *
     * Each island is a strip of sea lying a random gap (islands.gap_min .. gap_max) off the
     * delta shore, as long as islands.length_min .. length_max and up to islands.width wide,
     * tapering at both ends, with a noisy outline. Because it is cut from a band at a fixed
     * distance from the shore, it bends with the shore like a barrier island.
     * Islands keep out of river mouths and away from each other; islands smaller than
     * islands.min_area blocks are dropped.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Turns some sea cells into island land with region BAR.
     *
     * Raises:
     *     None
     */
    private void addIslands() {
        Rng rng = Rng.derive(seed, 0xBA25L);
        int wanted = rng.rangeInt(settings.integer("islands.min"), settings.integer("islands.max"));

        if (wanted <= 0) {
            return;
        }

        boolean[] land = new boolean[deltaLand.length];

        for (int index = 0; index < land.length; index++) {
            land[index] = map.surface[index] != TerrainMap.SEA;
        }

        float[] toLand = DistanceField.compute(land, map.width, map.depth);
        List<Integer> anchors = shoreAnchors();
        List<Vec2> mouths = new ArrayList<>();

        for (Channel channel : network.channels) {
            if (channel.outlet) {
                mouths.add(channel.end());
            }
        }

        int placed = 0;
        int tries = wanted * 25;

        for (int attempt = 0; attempt < tries && placed < wanted && !anchors.isEmpty(); attempt++) {
            int anchorCell = anchors.get(rng.rangeInt(0, anchors.size() - 1));
            Vec2 anchor = new Vec2(map.worldX(anchorCell % map.width), map.worldZ(anchorCell / map.width));

            double gap = rng.range(settings.num("islands.gap_min"), settings.num("islands.gap_max"));
            double length = rng.range(settings.num("islands.length_min"), settings.num("islands.length_max")) * shape.sizeMultiplier();
            double width = rng.range(settings.num("islands.width_min"), settings.num("islands.width_max")) * shape.sizeMultiplier();

            if (paintIsland(anchor, gap, length, width, toLand, mouths)) {
                placed++;
            }
        }

        if (placed < wanted) {
            network.notes.add("Islands: " + placed + " of " + wanted + " wanted fit");
        }
    }

    /**
     * Delta shore cells (delta land touching the open sea) on the seaward side of the coast.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Cell indexes usable as island anchors.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private List<Integer> shoreAnchors() {
        List<Integer> anchors = new ArrayList<>();

        for (int row = 1; row < map.depth - 1; row++) {
            for (int column = 1; column < map.width - 1; column++) {
                int index = map.index(column, row);
                Vec2 local = new Vec2(map.worldX(column), map.worldZ(row)).rotate(-shape.fanAngle());

                if (!deltaLand[index] || map.isWater(index) || local.z() < settings.num("islands.min_offshore")) {
                    continue;
                }

                boolean touchesSea = map.surface[index - 1] == TerrainMap.SEA
                        || map.surface[index + 1] == TerrainMap.SEA
                        || map.surface[index - map.width] == TerrainMap.SEA
                        || map.surface[index + map.width] == TerrainMap.SEA;

                if (touchesSea) {
                    anchors.add(index);
                }
            }
        }

        return anchors;
    }

    /**
     * Paint one shore-following island, or nothing when it does not fit.
     *
     * Args:
     *     anchor
     *         Shore point the island lies off.
     *     gap
     *         Water gap between the delta shore and the island, in blocks.
     *     length
     *         Island length along the shore.
     *     width
     *         Largest island width (across the shore).
     *     toLand
     *         Distance from each cell to land before any island was placed.
     *     mouths
     *         River mouth points to keep clear.
     *
     * Returns:
     *     True when the island was painted.
     *
     * Side effects:
     *     Writes surface, height and region of the island's cells.
     *
     * Raises:
     *     None
     */
    private boolean paintIsland(
            Vec2 anchor,
            double gap,
            double length,
            double width,
            float[] toLand,
            List<Vec2> mouths
    ) {
        double halfLength = length / 2.0;
        double mouthClear = settings.num("islands.mouth_clearance");
        double spacing = settings.num("islands.spacing");
        int minArea = settings.integer("islands.min_area");

        List<Integer> cells = new ArrayList<>();
        List<Double> depthInside = new ArrayList<>();

        boolean[] blocked = {false};

        forEachCellInDisc(anchor, halfLength + gap + width, (cell, distance) -> {
            if (blocked[0] || map.surface[cell] != TerrainMap.SEA) {
                return;
            }

            int column = cell % map.width;
            int row = cell / map.width;
            double x = map.worldX(column);
            double z = map.worldZ(row);

            double along = Math.min(1, distance / halfLength);
            double taper = Math.sqrt(Math.max(0, 1 - along * along));
            double wobble = barNoise.fbm2(x, z, Math.max(8, width * 2), 2) * width * settings.num("islands.edge_noise");
            double thickness = width * taper + wobble;

            double offset = toLand[cell] - gap;

            if (offset < 0 || offset > thickness || thickness < 1) {
                return;
            }

            Vec2 point = new Vec2(x, z);

            for (Vec2 mouth : mouths) {
                if (mouth.distance(point) < mouthClear) {
                    return;
                }
            }

            if (islandNearby(column, row, (int) Math.ceil(spacing))) {
                blocked[0] = true;
                return;
            }

            cells.add(cell);
            depthInside.add(Math.min(offset, thickness - offset));
        });

        if (blocked[0]) {
            return false;
        }

        List<Integer> keep = largestPiece(cells);

        if (keep.size() < minArea) {
            return false;
        }

        int maxHeight = settings.integer("island.max_height");
        boolean marshIsland = nearestDeltaSurface(anchor) == TerrainMap.MARSH;

        java.util.Set<Integer> kept = new java.util.HashSet<>(keep);

        for (int item = 0; item < cells.size(); item++) {
            int cell = cells.get(item);

            if (!kept.contains(cell)) {
                continue;
            }

            double inside = depthInside.get(item);
            boolean rim = inside < 1.2;

            map.region[cell] = TerrainMap.REGION_BAR;

            if (rim) {
                map.surface[cell] = TerrainMap.SAND;
                map.height[cell] = 1;
            } else if (marshIsland) {
                map.surface[cell] = TerrainMap.MARSH;
                map.height[cell] = 1;
            } else {
                map.surface[cell] = TerrainMap.GRASS;
                map.height[cell] = (short) (inside > 3 ? maxHeight : Math.max(1, maxHeight - 1));
            }
        }

        return true;
    }

    /**
     * The ground type of the delta land nearest to a shore point, so an island matches the
     * land it lies off (marsh next to marsh, grass next to grass). Sand rims are skipped.
     *
     * Args:
     *     anchor
     *         Shore point the island lies off.
     *
     * Returns:
     *     TerrainMap.MARSH or TerrainMap.GRASS (GRASS when nothing is found).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private byte nearestDeltaSurface(
            Vec2 anchor
    ) {
        double radius = settings.num("islands.inherit_radius");
        double[] best = {Double.MAX_VALUE};
        byte[] surface = {TerrainMap.GRASS};

        forEachCellInDisc(anchor, radius, (cell, distance) -> {
            boolean deltaGround = map.region[cell] == TerrainMap.REGION_DELTA && !map.isWater(cell);
            byte type = map.surface[cell];
            boolean usable = type == TerrainMap.MARSH || type == TerrainMap.GRASS;

            if (deltaGround && usable && distance < best[0]) {
                best[0] = distance;
                surface[0] = type;
            }
        });

        return surface[0];
    }

    /**
     * The largest side-connected piece of a set of cells (drops crumbs around an island).
     *
     * Args:
     *     cells
     *         Cell indexes.
     *
     * Returns:
     *     The cells of the largest connected piece.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private List<Integer> largestPiece(
            List<Integer> cells
    ) {
        java.util.Set<Integer> remaining = new java.util.HashSet<>(cells);
        List<Integer> best = new ArrayList<>();
        int[] steps = {1, -1, map.width, -map.width};

        while (!remaining.isEmpty()) {
            int first = remaining.iterator().next();
            List<Integer> piece = new ArrayList<>();
            java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();

            remaining.remove(first);
            queue.add(first);

            while (!queue.isEmpty()) {
                int cell = queue.poll();
                piece.add(cell);

                for (int step : steps) {
                    int next = cell + step;
                    boolean wrapsRow = (step == 1 || step == -1) && next / map.width != cell / map.width;

                    if (!wrapsRow && remaining.remove(next)) {
                        queue.add(next);
                    }
                }
            }

            if (piece.size() > best.size()) {
                best = piece;
            }
        }

        return best;
    }

    /**
     * Whether an island cell already lies within a distance.
     *
     * Args:
     *     column
     *         Column number.
     *     row
     *         Row number.
     *     distance
     *         Search distance in blocks.
     *
     * Returns:
     *     True when another island is that close.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private boolean islandNearby(
            int column,
            int row,
            int distance
    ) {
        for (int dz = -distance; dz <= distance; dz++) {
            for (int dx = -distance; dx <= distance; dx++) {
                if (!map.inside(column + dx, row + dz)) {
                    continue;
                }

                if (map.region[map.index(column + dx, row + dz)] == TerrainMap.REGION_BAR) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Scatter bushes and trees on dry grass and reeds in marsh.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes the vegetation layer.
     *
     * Raises:
     *     None
     */
    private void addVegetation() {
        double bushDelta = settings.num("veg.bush_chance_delta");
        double treeDelta = settings.num("veg.tree_chance_delta");
        double flowerDelta = settings.num("veg.flower_chance_delta");
        double bushMainland = settings.num("veg.bush_chance_mainland");
        double treeMainland = settings.num("veg.tree_chance_mainland");
        double flowerMainland = settings.num("veg.flower_chance_mainland");
        double reedChance = settings.num("veg.reed_chance");
        double marshBush = settings.num("veg.marsh_bush_chance");
        double marshFlower = settings.num("veg.marsh_flower_chance");
        double lilyChance = settings.num("veg.lily_chance");
        int treeSpacing = settings.integer("veg.tree_spacing");

        Rng rng = Rng.derive(seed, 0x7EE5L);

        for (int row = 0; row < map.depth; row++) {
            for (int column = 0; column < map.width; column++) {
                int index = map.index(column, row);
                double roll = rng.nextDouble();
                byte surface = map.surface[index];

                if (surface == TerrainMap.POND) {
                    if (roll < lilyChance) {
                        map.vegetation[index] = TerrainMap.VEG_LILY;
                    }

                    continue;
                }

                if (surface == TerrainMap.MARSH) {
                    map.vegetation[index] = pick(roll, reedChance, marshBush, marshFlower);
                    continue;
                }

                if (surface != TerrainMap.GRASS || touchesWater(column, row)) {
                    continue;
                }

                boolean delta = map.region[index] != TerrainMap.REGION_MAINLAND;
                double treeChance = delta ? treeDelta : treeMainland;
                double bushChance = delta ? bushDelta : bushMainland;
                double flowerChance = delta ? flowerDelta : flowerMainland;

                if (roll < treeChance && !treeNearby(column, row, treeSpacing)) {
                    map.vegetation[index] = TerrainMap.VEG_TREE;
                } else if (roll < treeChance + bushChance) {
                    map.vegetation[index] = TerrainMap.VEG_BUSH;
                } else if (roll < treeChance + bushChance + flowerChance) {
                    map.vegetation[index] = TerrainMap.VEG_FLOWER;
                }
            }
        }
    }

    /**
     * Choose marsh vegetation from one random roll.
     *
     * Args:
     *     roll
     *         Random value in [0, 1).
     *     reedChance
     *         Chance of reeds.
     *     bushChance
     *         Chance of a bush.
     *     flowerChance
     *         Chance of a flower.
     *
     * Returns:
     *     The vegetation code (VEG_NONE when nothing is placed).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static byte pick(
            double roll,
            double reedChance,
            double bushChance,
            double flowerChance
    ) {
        if (roll < reedChance) {
            return TerrainMap.VEG_REED;
        }

        if (roll < reedChance + bushChance) {
            return TerrainMap.VEG_BUSH;
        }

        if (roll < reedChance + bushChance + flowerChance) {
            return TerrainMap.VEG_FLOWER;
        }

        return TerrainMap.VEG_NONE;
    }

    /**
     * Whether a cell has water directly next to it.
     *
     * Args:
     *     column
     *         Column number.
     *     row
     *         Row number.
     *
     * Returns:
     *     True when one of the 8 neighbours is water.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private boolean touchesWater(
            int column,
            int row
    ) {
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (map.inside(column + dx, row + dz) && map.isWater(map.index(column + dx, row + dz))) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Whether a tree already stands within a distance (looking only at earlier cells).
     *
     * Args:
     *     column
     *         Column number.
     *     row
     *         Row number.
     *     spacing
     *         Minimum distance between trees in blocks.
     *
     * Returns:
     *     True when a tree is too close.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private boolean treeNearby(
            int column,
            int row,
            int spacing
    ) {
        for (int dz = -spacing; dz <= 0; dz++) {
            for (int dx = -spacing; dx <= spacing; dx++) {
                if (!map.inside(column + dx, row + dz)) {
                    continue;
                }

                if (map.vegetation[map.index(column + dx, row + dz)] == TerrainMap.VEG_TREE) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Callback for cells inside a disc.
     */
    @FunctionalInterface
    private interface CellVisitor {

        /**
         * Visit one cell.
         *
         * Args:
         *     cell
         *         Cell index.
         *     distance
         *         Distance from the disc center in blocks.
         *
         * Returns:
         *     None
         *
         * Side effects:
         *     Defined by the caller.
         *
         * Raises:
         *     None
         */
        void visit(
                int cell,
                double distance
        );
    }

    /**
     * Call a visitor for every map cell whose center lies inside a disc.
     *
     * Args:
     *     center
     *         Disc center.
     *     radius
     *         Disc radius in blocks.
     *     visitor
     *         Called once per cell inside.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Whatever the visitor does.
     *
     * Raises:
     *     None
     */
    private void forEachCellInDisc(
            Vec2 center,
            double radius,
            CellVisitor visitor
    ) {
        int firstColumn = (int) Math.floor(center.x() - radius) - map.minX;
        int lastColumn = (int) Math.ceil(center.x() + radius) - map.minX;
        int firstRow = (int) Math.floor(center.z() - radius) - map.minZ;
        int lastRow = (int) Math.ceil(center.z() + radius) - map.minZ;

        for (int row = firstRow; row <= lastRow; row++) {
            for (int column = firstColumn; column <= lastColumn; column++) {
                if (!map.inside(column, row)) {
                    continue;
                }

                double dx = map.worldX(column) - center.x();
                double dz = map.worldZ(row) - center.z();
                double distance = Math.sqrt(dx * dx + dz * dz);

                if (distance <= radius) {
                    visitor.visit(map.index(column, row), distance);
                }
            }
        }
    }

    /**
     * How far seaward a position is, from the apex (0) to the delta front (1),
     * measured along the fan axis.
     *
     * Args:
     *     x
     *         Block x.
     *     z
     *         Block z.
     *
     * Returns:
     *     Fraction clamped to [0, 1].
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private double seawardFraction(
            double x,
            double z
    ) {
        Vec2 local = new Vec2(x, z).rotate(-shape.fanAngle());
        double fraction = (local.z() + shape.inland()) / shape.total();
        double wobble = heightNoise.fbm2(x + 913, z - 377, settings.num("delta.zone_wobble_scale"), 3)
                * settings.num("delta.zone_wobble");

        return Math.max(0, Math.min(1, fraction + wobble));
    }
}

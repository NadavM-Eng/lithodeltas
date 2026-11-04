package net.lithodeltas.world;

import java.util.ArrayList;
import java.util.List;

import net.lithodeltas.delta.DeltaSettings;
import net.lithodeltas.delta.TerrainMap;
import net.lithodeltas.delta.Vec2;

/**
 * Lays a lab-generated delta onto a real river mouth.
 *
 * The lab works in its own frame: x across the river, z along it (inland negative, sea
 * positive) and a straight coast at z = 0. Here that frame is bent onto the world:
 *     - Inland (z below 0), z is the distance up the real river's center line, so the
 *       delta's inland part follows the real, curving river.
 *     - Seaward, z continues straight out along the river's direction at the mouth.
 *     - Each strip across the river is shifted along the river so the lab's coast lands on
 *       the real coast (the real coast is rarely straight or square to the river).
 * Delta cells get weight 1; around them the weight fades to 0 over placement.fade_width
 * blocks, so the delta blends into the real terrain (a gentle ramp, no walls).
 */
public final class DeltaPlacement {

    private final DeltaSettings settings;
    private final TerrainSampler sampler;

    /**
     * Create a placer.
     *
     * Args:
     *     settings
     *         The mouths.* and placement.* settings.
     *     sampler
     *         Reads the world's continents value (to find the real coast).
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
    public DeltaPlacement(
            DeltaSettings settings,
            TerrainSampler sampler
    ) {
        this.settings = settings;
        this.sampler = sampler;
    }

    /**
     * Place a lab delta at a mouth.
     *
     * Args:
     *     map
     *         The lab delta (TerrainBuilder output).
     *     mouth
     *         The real mouth, with the river's center line.
     *
     * Returns:
     *     The placed delta in world blocks.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public DeltaRaster place(
            TerrainMap map,
            RiverMouth mouth
    ) {
        RiverFrame frame = new RiverFrame(smooth(mouth.centerLine()));
        double[] shift = coastShift(map, frame);
        List<double[]> cells = mapCells(map, frame, shift);

        return rasterize(cells, mouth, frame);
    }

    /**
     * Smooth the traced center line with a moving average.
     *
     * Args:
     *     line
     *         Center line from the mouth upstream.
     *
     * Returns:
     *     The smoothed line (same number of points; the mouth point is kept).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private List<Vec2> smooth(
            List<Vec2> line
    ) {
        int half = settings.integer("placement.centerline_smoothing");
        List<Vec2> smoothed = new ArrayList<>();
        smoothed.add(line.get(0));

        for (int index = 1; index < line.size(); index++) {
            // Symmetric window that shrinks toward the ends, so the line has no kink near the
            // mouth (a kink opened a straight gap across the whole delta).
            int reach = Math.min(half, Math.min(index, line.size() - 1 - index));
            int from = index - reach;
            int to = index + reach;
            double sumX = 0;
            double sumZ = 0;

            for (int other = from; other <= to; other++) {
                sumX += line.get(other).x();
                sumZ += line.get(other).z();
            }

            smoothed.add(new Vec2(sumX / (to - from + 1), sumZ / (to - from + 1)));
        }

        return smoothed;
    }

    /**
     * For each strip across the river, how far along the river the real coast lies compared
     * with the coast at the mouth.
     *
     * Args:
     *     map
     *         The lab delta (its x range sets which strips are needed).
     *     frame
     *         The bent river frame.
     *
     * Returns:
     *     Shift in blocks per lab column (positive = real coast further out to sea).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private double[] coastShift(
            TerrainMap map,
            RiverFrame frame
    ) {
        int lateralStep = settings.integer("placement.coast_lateral_step");
        int samples = map.width / lateralStep + 2;
        double[] raw = new double[samples];
        boolean[] found = new boolean[samples];
        double atMouth = coastAlong(frame, 0);

        for (int sample = 0; sample < samples; sample++) {
            double lateral = map.worldX(Math.min(map.width - 1, sample * lateralStep));
            double coast = coastAlong(frame, lateral);

            if (!Double.isNaN(coast) && !Double.isNaN(atMouth)) {
                double limit = settings.num("placement.coast_max_shift");
                raw[sample] = Math.max(-limit, Math.min(limit, coast - atMouth));
                found[sample] = true;
            }
        }

        int half = settings.integer("placement.coast_shift_smoothing");
        double[] shift = new double[map.width];

        for (int column = 0; column < map.width; column++) {
            int center = column / lateralStep;
            double sum = 0;
            int count = 0;

            for (int sample = Math.max(0, center - half); sample <= Math.min(samples - 1, center + half); sample++) {
                if (found[sample]) {
                    sum += raw[sample];
                    count++;
                }
            }

            shift[column] = count == 0 ? 0 : sum / count;
        }

        return shift;
    }

    /**
     * Distance along the river (from the mouth, sea positive) where a strip first reaches
     * the sea, by the continents value.
     *
     * Args:
     *     frame
     *         The bent river frame.
     *     lateral
     *         Distance across the river (lab x).
     *
     * Returns:
     *     The along-river distance, or NaN if the strip never reaches the sea.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private double coastAlong(
            RiverFrame frame,
            double lateral
    ) {
        double coast = settings.num("mouths.coast_threshold");
        double step = settings.num("placement.coast_search_step");
        double start = -settings.num("placement.coast_search_inland");
        double end = settings.num("placement.coast_search_seaward");

        for (double along = start; along <= end; along += step) {
            Vec2 point = frame.toWorld(lateral, along);

            if (sampler.continents(point.x(), point.z()) <= coast) {
                return along;
            }
        }

        return Double.NaN;
    }

    /**
     * Map every delta cell of the lab map into world positions.
     *
     * Kept cells: delta land and water, the lab's river channel for
     * placement.upstream_blend blocks above the delta (fading out along the river, so the
     * delta's channel narrows into the real river gradually) and the shallow sea shelf near
     * delta land.
     *
     * Args:
     *     map
     *         The lab delta.
     *     frame
     *         The bent river frame.
     *     shift
     *         Coast shift per lab column.
     *
     * Returns:
     *     Entries {world x, world z, top y, kind (0 land, 1 inland water, 2 sea),
     *     lab surface, lab vegetation, weight}.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private List<double[]> mapCells(
            TerrainMap map,
            RiverFrame frame,
            double[] shift
    ) {
        int waterTop = settings.integer("placement.water_top_y");
        int landOffset = settings.integer("placement.land_offset");
        int shelfDepth = settings.integer("placement.shelf_include_depth");
        int supersample = settings.integer("placement.supersample");
        double shelfDistance = settings.num("placement.shelf_include_distance");
        double upstreamBlend = settings.num("placement.upstream_blend");
        boolean[] deltaCells = new boolean[map.width * map.depth];

        for (int index = 0; index < deltaCells.length; index++) {
            deltaCells[index] = map.region[index] != TerrainMap.REGION_MAINLAND && !map.isWater(index);
        }

        float[] toDelta = net.lithodeltas.delta.DistanceField.compute(deltaCells, map.width, map.depth);
        List<double[]> cells = new ArrayList<>();

        for (int row = 0; row < map.depth; row++) {
            for (int column = 0; column < map.width; column++) {
                int index = map.index(column, row);
                byte surface = map.surface[index];
                boolean deltaRegion = map.region[index] != TerrainMap.REGION_MAINLAND;
                boolean inlandWater = surface == TerrainMap.CHANNEL || surface == TerrainMap.POND;
                boolean upstreamChannel = inlandWater && !deltaRegion && toDelta[index] <= upstreamBlend;
                boolean shelf = surface == TerrainMap.SEA && map.height[index] >= -shelfDepth
                        && toDelta[index] <= shelfDistance;

                if (!deltaRegion && !upstreamChannel && !shelf) {
                    continue;
                }

                double weight = 1;

                if (upstreamChannel) {
                    double t = 1 - toDelta[index] / upstreamBlend;
                    weight = t * t * (3 - 2 * t);
                }

                int height = map.height[index];
                boolean water = map.isWater(index);
                int top = water ? waterTop + height : waterTop + Math.max(0, height + landOffset);
                int kind = !water ? 0 : surface == TerrainMap.SEA ? 2 : 1;

                for (int sz = 0; sz < supersample; sz++) {
                    for (int sx = 0; sx < supersample; sx++) {
                        double lateral = map.worldX(column) - 0.5 + (sx + 0.5) / supersample;
                        double along = map.worldZ(row) - 0.5 + (sz + 0.5) / supersample + shift[column];
                        Vec2 world = frame.toWorld(lateral, along);
                        cells.add(new double[]{world.x(), world.z(), top, kind, surface,
                                map.vegetation[index], weight});
                    }
                }
            }
        }

        return cells;
    }

    /**
     * Put the mapped cells on a block grid, smooth the delta's heights and add the fade
     * ring around it.
     *
     * Args:
     *     cells
     *         Mapped cells (see mapCells).
     *     mouth
     *         The real mouth.
     *     frame
     *         The bent river frame (for the land biome sample point).
     *
     * Returns:
     *     The finished raster.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private DeltaRaster rasterize(
            List<double[]> cells,
            RiverMouth mouth,
            RiverFrame frame
    ) {
        int fade = settings.integer("placement.fade_width");
        double minX = Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxZ = -Double.MAX_VALUE;

        for (double[] cell : cells) {
            minX = Math.min(minX, cell[0]);
            minZ = Math.min(minZ, cell[1]);
            maxX = Math.max(maxX, cell[0]);
            maxZ = Math.max(maxZ, cell[1]);
        }

        int margin = Math.max(settings.integer("placement.fade_max"),
                settings.integer("placement.valley_width") + settings.integer("placement.valley_inner"))
                + (int) Math.ceil(settings.num("placement.fade_edge_noise")) + 2;
        int boxX = (int) Math.floor(minX) - margin;
        int boxZ = (int) Math.floor(minZ) - margin;
        int width = (int) Math.ceil(maxX) - boxX + margin + 1;
        int depth = (int) Math.ceil(maxZ) - boxZ + margin + 1;
        int size = width * depth;
        float[] weight = new float[size];
        float[] top = new float[size];
        byte[] kind = new byte[size];
        byte[] surface = new byte[size];
        byte[] vegetation = new byte[size];
        boolean[] source = new boolean[size];
        boolean[] carveOnly = new boolean[size];
        java.util.Arrays.fill(surface, (byte) -1);

        for (double[] cell : cells) {
            int column = (int) Math.floor(cell[0]) - boxX;
            int row = (int) Math.floor(cell[1]) - boxZ;
            int index = row * width + column;

            source[index] = true;
            top[index] = (float) cell[2];
            kind[index] = (byte) cell[3];
            surface[index] = (byte) cell[4];
            vegetation[index] = (byte) cell[5];
            weight[index] = (float) Math.max(weight[index], cell[6]);
            carveOnly[index] = cell[3] == 1 && cell[6] < 1;
        }

        closeGaps(source, top, kind, surface, vegetation, weight, carveOnly, width, depth);
        fillGaps(source, top, kind, surface, weight, width, depth);
        smoothTops(top, source, width, depth);
        keepWaterLevels(top, source, kind);
        clearPondsNearSea(top, source, kind, surface, vegetation, width, depth);
        smoothOutline(top, source, kind, surface, vegetation, width, depth);
        removeSpecks(top, source, kind, width, depth);
        addShores(source, top, kind, surface, vegetation, width, depth);
        thinTreesNearSea(source, kind, vegetation, boxX, boxZ, width, depth);
        float[] realTop = new float[size];
        float[] blend = new float[size];
        float[] valley = valleyField(source, width, depth);
        int valleyX = boxX;
        int valleyZ = boxZ;
        int valleyWidth = width;
        int valleyDepth = depth;
        ValleyField field = (x, z) -> {
            int column = x - valleyX;
            int row = z - valleyZ;
            boolean inside = column >= 0 && row >= 0 && column < valleyWidth && row < valleyDepth;

            return inside ? valley[row * valleyWidth + column] : 0;
        };
        fadeRing(source, top, kind, surface, weight, carveOnly, realTop, blend, field, boxX, boxZ, width, depth, fade);

        List<Vec2> biomeSamples = biomeSamplePoints(frame, mouth);
        Vec2 upstream = biomeSamples.get(0);
        double landContinents = sampler.continents(upstream.x(), upstream.z());

        Vec2 seaSample = mouth.position().add(mouth.seaDirection().scale(settings.num("placement.sea_biome_distance")));
        Vec2 riverSample = frame.toWorld(0, -settings.num("placement.river_biome_upstream"));

        return new DeltaRaster(boxX, boxZ, width, depth, weight, top, kind, surface, vegetation,
                carveOnly, realTop, blend, valley, landContinents, biomeSamples, seaSample, riverSample);
    }

    /**
     * Close thin gaps inside the delta: where the bent frame stretches the lab map (the outer
     * side of a river bend), whole rows of blocks get no lab cell. Such a block, with delta
     * cells on both opposite sides within placement.gap_max blocks (along x, z or a diagonal),
     * takes the values of the nearer of the two. Outer edges are never filled (they have delta
     * on one side only).
     *
     * Args:
     *     source
     *         Which cells got a lab cell (filled ones become true).
     *     top
     *         Heights.
     *     kind
     *         Land/water kinds.
     *     surface
     *         Lab surface codes.
     *     vegetation
     *         Lab vegetation codes.
     *     weight
     *         Delta weights.
     *     carveOnly
     *         Carve-only flags.
     *     width
     *         Box width.
     *     depth
     *         Box depth.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Fills the arrays in place.
     *
     * Raises:
     *     None
     */
    private void closeGaps(
            boolean[] source,
            float[] top,
            byte[] kind,
            byte[] surface,
            byte[] vegetation,
            float[] weight,
            boolean[] carveOnly,
            int width,
            int depth
    ) {
        int gap = settings.integer("placement.gap_max");
        int[][] axes = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};
        boolean[] before = source.clone();

        for (int row = 0; row < depth; row++) {
            for (int column = 0; column < width; column++) {
                int index = row * width + column;

                if (before[index]) {
                    continue;
                }

                int best = -1;
                int bestDistance = Integer.MAX_VALUE;

                for (int[] axis : axes) {
                    int forward = nearestAlong(before, width, depth, column, row, axis[0], axis[1], gap);
                    int backward = nearestAlong(before, width, depth, column, row, -axis[0], -axis[1], gap);

                    if (forward < 0 || backward < 0) {
                        continue;
                    }

                    int forwardDistance = Math.max(Math.abs(forward % width - column), Math.abs(forward / width - row));
                    int backwardDistance = Math.max(Math.abs(backward % width - column), Math.abs(backward / width - row));
                    int nearer = forwardDistance <= backwardDistance ? forward : backward;
                    int distance = Math.min(forwardDistance, backwardDistance);

                    if (distance < bestDistance) {
                        best = nearer;
                        bestDistance = distance;
                    }
                }

                if (best < 0) {
                    continue;
                }

                source[index] = true;
                top[index] = top[best];
                kind[index] = kind[best];
                surface[index] = surface[best];
                vegetation[index] = vegetation[best];
                weight[index] = weight[best];
                carveOnly[index] = carveOnly[best];
            }
        }
    }

    /**
     * The first delta cell walking from a cell in one direction, within a distance.
     *
     * Args:
     *     source
     *         Delta cells.
     *     width
     *         Box width.
     *     depth
     *         Box depth.
     *     column
     *         Start column.
     *     row
     *         Start row.
     *     stepX
     *         Step along x (-1, 0, 1).
     *     stepZ
     *         Step along z (-1, 0, 1).
     *     limit
     *         Most steps.
     *
     * Returns:
     *     The cell index, or -1.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static int nearestAlong(
            boolean[] source,
            int width,
            int depth,
            int column,
            int row,
            int stepX,
            int stepZ,
            int limit
    ) {
        for (int step = 1; step <= limit; step++) {
            int x = column + stepX * step;
            int z = row + stepZ * step;

            if (x < 0 || z < 0 || x >= width || z >= depth) {
                return -1;
            }

            if (source[z * width + x]) {
                return z * width + x;
            }
        }

        return -1;
    }

    /**
     * Fill single-block gaps the bent frame leaves between mapped lab cells (they showed up
     * in game as straight dashed lines of the beach biome's sand). A cell with at least
     * placement.gap_neighbours delta neighbours (of 8) joins the delta and copies the most
     * common neighbour's values.
     *
     * Args:
     *     source
     *         Delta cells (gaps are added).
     *     top
     *         Heights.
     *     kind
     *         Land/water kinds.
     *     surface
     *         Lab surfaces.
     *     weight
     *         Weights.
     *     width
     *         Raster width.
     *     depth
     *         Raster depth.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes all arrays for filled gaps.
     *
     * Raises:
     *     None
     */
    private void fillGaps(
            boolean[] source,
            float[] top,
            byte[] kind,
            byte[] surface,
            float[] weight,
            int width,
            int depth
    ) {
        int needed = settings.integer("placement.gap_neighbours");

        for (int pass = 0; pass < settings.integer("placement.gap_passes"); pass++) {
            boolean[] before = source.clone();

            for (int row = 1; row < depth - 1; row++) {
                for (int column = 1; column < width - 1; column++) {
                    int index = row * width + column;

                    if (before[index]) {
                        continue;
                    }

                    int count = 0;
                    int land = 0;
                    float sum = 0;
                    float strongest = 0;
                    int example = -1;

                    for (int dz = -1; dz <= 1; dz++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            int other = index + dz * width + dx;

                            if (other == index || !before[other]) {
                                continue;
                            }

                            count++;
                            sum += top[other];
                            strongest = Math.max(strongest, weight[other]);
                            land += kind[other] == 0 ? 1 : 0;

                            if (example < 0 || (kind[other] == 0) == (land * 2 > count)) {
                                example = other;
                            }
                        }
                    }

                    if (count < needed) {
                        continue;
                    }

                    source[index] = true;
                    top[index] = sum / count;
                    kind[index] = kind[example];
                    surface[index] = surface[example];
                    weight[index] = strongest;
                }
            }
        }
    }

    /**
     * After smoothing, keep land at or above the water surface and water below it, so shores
     * are not drowned and channels do not dry up.
     *
     * Args:
     *     top
     *         Heights.
     *     source
     *         Delta cells.
     *     kind
     *         Land/water kinds.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes top.
     *
     * Raises:
     *     None
     */
    private void keepWaterLevels(
            float[] top,
            boolean[] source,
            byte[] kind
    ) {
        float waterTop = settings.integer("placement.water_top_y");

        for (int index = 0; index < top.length; index++) {
            if (!source[index]) {
                continue;
            }

            if (kind[index] == 0) {
                top[index] = Math.max(Math.round(top[index]), waterTop);
            } else {
                top[index] = Math.min(top[index], waterTop - 1);
            }
        }
    }

    /**
     * Remove small raised or sunken specks on delta land (1-4 block patches one block above
     * or below their surroundings, reported in game as "random blocks"): a land cell with
     * fewer than placement.speck_min_same same-height land neighbours (of 8) takes the most
     * common neighbouring land height. Repeated placement.speck_passes times.
     *
     * Args:
     *     top
     *         Heights (land heights are whole numbers here).
     *     source
     *         Delta cells.
     *     kind
     *         Land/water kinds.
     *     width
     *         Raster width.
     *     depth
     *         Raster depth.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes top.
     *
     * Raises:
     *     None
     */
    private void removeSpecks(
            float[] top,
            boolean[] source,
            byte[] kind,
            int width,
            int depth
    ) {
        int minSame = settings.integer("placement.speck_min_same");

        for (int pass = 0; pass < settings.integer("placement.speck_passes"); pass++) {
            float[] before = top.clone();

            for (int row = 1; row < depth - 1; row++) {
                for (int column = 1; column < width - 1; column++) {
                    int index = row * width + column;

                    if (!source[index] || kind[index] != 0) {
                        continue;
                    }

                    java.util.Map<Float, Integer> counts = new java.util.HashMap<>();
                    int same = 0;

                    for (int dz = -1; dz <= 1; dz++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            int other = index + dz * width + dx;

                            if (other == index || !source[other] || kind[other] != 0) {
                                continue;
                            }

                            counts.merge(before[other], 1, Integer::sum);
                            same += before[other] == before[index] ? 1 : 0;
                        }
                    }

                    if (same >= minSame || counts.isEmpty()) {
                        continue;
                    }

                    float best = before[index];
                    int bestCount = -1;

                    for (java.util.Map.Entry<Float, Integer> entry : counts.entrySet()) {
                        if (entry.getValue() > bestCount) {
                            best = entry.getKey();
                            bestCount = entry.getValue();
                        }
                    }

                    top[index] = best;
                }
            }
        }
    }

    /**
     * Lithosphere-style sandy shores on the delta's sea edge: delta land within
     * placement.shore_width blocks of the sea becomes sand, rising from the water in steps of
     * one block every placement.shore_step blocks; the sea floor within
     * placement.shore_underwater blocks of land is sand too, going down in terraces of one block
     * every placement.shore_underwater_step blocks.
     *
     * Args:
     *     source
     *         Delta cells.
     *     top
     *         Heights.
     *     kind
     *         Land/water kinds.
     *     surface
     *         Lab surfaces (shore cells become SAND).
     *     vegetation
     *         Lab plants (cleared on the sand).
     *     width
     *         Raster width.
     *     depth
     *         Raster depth.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes top, surface and vegetation.
     *
     * Raises:
     *     None
     */
    private void addShores(
            boolean[] source,
            float[] top,
            byte[] kind,
            byte[] surface,
            byte[] vegetation,
            int width,
            int depth
    ) {
        boolean[] sea = new boolean[top.length];
        boolean[] land = new boolean[top.length];

        for (int index = 0; index < top.length; index++) {
            sea[index] = source[index] && kind[index] == 2;
            land[index] = source[index] && kind[index] == 0;
        }

        float[] toSea = net.lithodeltas.delta.DistanceField.compute(sea, width, depth);
        float[] toLand = net.lithodeltas.delta.DistanceField.compute(land, width, depth);
        double shoreWidth = settings.num("placement.shore_width");
        double step = settings.num("placement.shore_step");
        double underwater = settings.num("placement.shore_underwater");
        double underStep = settings.num("placement.shore_underwater_step");
        float waterTop = settings.integer("placement.water_top_y");

        for (int index = 0; index < top.length; index++) {
            if (land[index] && toSea[index] <= shoreWidth) {
                surface[index] = TerrainMap.SAND;
                vegetation[index] = TerrainMap.VEG_NONE;
                top[index] = (float) Math.min(top[index], waterTop + Math.floor((toSea[index] - 1) / step));
            }

            if (sea[index] && toLand[index] <= underwater) {
                surface[index] = TerrainMap.SAND;
                double terrace = waterTop - 1 - Math.floor((toLand[index] - 1) / underStep);
                top[index] = (float) Math.min(top[index], terrace);
            }
        }
    }

    /**
     * Fewer trees toward the sea: a tree cell closer than tree_sea_fade blocks to open sea keeps
     * its tree only with a chance growing from tree_sea_min_share at the shore to 1.
     *
     * Args:
     *     source
     *         Which cells belong to the delta.
     *     kind
     *         0 land, 1 inland water, 2 sea.
     *     vegetation
     *         Lab vegetation codes (trees removed in place).
     *     boxX
     *         Box west edge (for a position-based random).
     *     boxZ
     *         Box north edge.
     *     width
     *         Box width.
     *     depth
     *         Box depth.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Changes vegetation in place.
     *
     * Raises:
     *     None
     */
    private void thinTreesNearSea(
            boolean[] source,
            byte[] kind,
            byte[] vegetation,
            int boxX,
            int boxZ,
            int width,
            int depth
    ) {
        double fade = settings.num("placement.tree_sea_fade");
        double minShare = settings.num("placement.tree_sea_min_share");
        boolean[] sea = new boolean[kind.length];

        for (int index = 0; index < kind.length; index++) {
            sea[index] = source[index] && kind[index] == 2;
        }

        float[] toSea = net.lithodeltas.delta.DistanceField.compute(sea, width, depth);

        for (int index = 0; index < kind.length; index++) {
            if (vegetation[index] != TerrainMap.VEG_TREE || toSea[index] >= fade) {
                continue;
            }

            double keep = minShare + (1 - minShare) * toSea[index] / fade;
            long hash = (index % width + boxX) * 341873128712L ^ (index / width + boxZ) * 132897987541L;
            double roll = ((hash ^ (hash >>> 29)) * 0x9E3779B97F4A7C15L >>> 11) / (double) (1L << 53);

            if (roll >= keep) {
                vegetation[index] = TerrainMap.VEG_BUSH;
            }
        }
    }

    /**
     * Fill marsh ponds close to the open sea with land, so the sea edge is one clean shoreline
     * instead of a maze of ponds and thin land bits (channels are kept).
     *
     * Args:
     *     top
     *         Heights (filled ponds get the water surface height, level with the marsh).
     *     source
     *         Which cells belong to the delta.
     *     kind
     *         0 land, 1 inland water, 2 sea.
     *     surface
     *         Lab surface codes.
     *     vegetation
     *         Lab vegetation codes.
     *     width
     *         Box width.
     *     depth
     *         Box depth.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Changes the arrays in place.
     *
     * Raises:
     *     None
     */
    private void clearPondsNearSea(
            float[] top,
            boolean[] source,
            byte[] kind,
            byte[] surface,
            byte[] vegetation,
            int width,
            int depth
    ) {
        double clear = settings.num("placement.pond_sea_clear");
        float landTop = settings.integer("placement.water_top_y");
        boolean[] sea = new boolean[kind.length];

        for (int index = 0; index < kind.length; index++) {
            sea[index] = source[index] && kind[index] == 2;
        }

        float[] toSea = net.lithodeltas.delta.DistanceField.compute(sea, width, depth);

        for (int index = 0; index < kind.length; index++) {
            if (source[index] && surface[index] == TerrainMap.POND && toSea[index] < clear) {
                kind[index] = 0;
                surface[index] = TerrainMap.MARSH;
                vegetation[index] = TerrainMap.VEG_NONE;
                top[index] = landTop;
            }
        }
    }

    /**
     * Round off the delta's sea outline: a land or sea cell takes whichever of the two is
     * the majority within outline_radius blocks, so the coast becomes gradual curves instead
     * of a jagged block-by-block edge. Channels and ponds are never changed and do not vote.
     *
     * Args:
     *     top
     *         Heights (changed where a cell flips).
     *     source
     *         Which cells belong to the delta.
     *     kind
     *         0 land, 1 inland water, 2 sea (changed where a cell flips).
     *     surface
     *         Lab surface codes (changed where a cell flips).
     *     vegetation
     *         Lab vegetation codes (cleared where a cell flips).
     *     width
     *         Box width.
     *     depth
     *         Box depth.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Changes the arrays in place.
     *
     * Raises:
     *     None
     */
    private void smoothOutline(
            float[] top,
            boolean[] source,
            byte[] kind,
            byte[] surface,
            byte[] vegetation,
            int width,
            int depth
    ) {
        int radius = settings.integer("placement.outline_radius");

        for (int pass = 0; pass < settings.integer("placement.outline_passes"); pass++) {
            byte[] kindBefore = kind.clone();
            float[] topBefore = top.clone();
            byte[] surfaceBefore = surface.clone();

            for (int row = radius; row < depth - radius; row++) {
                for (int column = radius; column < width - radius; column++) {
                    int index = row * width + column;

                    if (!source[index] || kindBefore[index] == 1) {
                        continue;
                    }

                    int land = 0;
                    int sea = 0;
                    float landTop = 0;
                    float seaTop = 0;
                    int[] landSurfaces = new int[8];

                    for (int dz = -radius; dz <= radius; dz++) {
                        for (int dx = -radius; dx <= radius; dx++) {
                            if (dx * dx + dz * dz > radius * radius) {
                                continue;
                            }

                            int other = index + dz * width + dx;

                            if (!source[other] || kindBefore[other] == 1) {
                                continue;
                            }

                            if (kindBefore[other] == 0) {
                                land++;
                                landTop += topBefore[other];
                                landSurfaces[Math.max(0, Math.min(7, surfaceBefore[other]))]++;
                            } else {
                                sea++;
                                seaTop += topBefore[other];
                            }
                        }
                    }

                    if (kindBefore[index] == 2 && land > sea) {
                        int best = TerrainMap.SAND;

                        for (int code = 0; code < landSurfaces.length; code++) {
                            if (landSurfaces[code] > landSurfaces[best]) {
                                best = code;
                            }
                        }

                        kind[index] = 0;
                        top[index] = Math.round(landTop / land);
                        surface[index] = (byte) best;
                        vegetation[index] = TerrainMap.VEG_NONE;
                    } else if (kindBefore[index] == 0 && sea > land) {
                        kind[index] = 2;
                        top[index] = seaTop / sea;
                        surface[index] = TerrainMap.SEA;
                        vegetation[index] = TerrainMap.VEG_NONE;
                    }
                }
            }
        }
    }

    /**
     * Where a mouth's delta will read its land biome, without planning the whole delta
     * (the same points place() uses).
     *
     * Args:
     *     mouth
     *         The real mouth, with the river's center line.
     *
     * Returns:
     *     The sample points, best first.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public List<Vec2> biomeSamples(
            RiverMouth mouth
    ) {
        RiverFrame frame = new RiverFrame(smooth(mouth.centerLine()));

        return biomeSamplePoints(frame, mouth);
    }

    /**
     * Where the delta's land biome may be read, best first: on the river banks (beside the
     * river, not in it, which has the river biome), the higher bank first, starting
     * biome_sample_upstream blocks upstream; at each distance the bank offsets in
     * biome_sample_banks are tried in order, then the next step upstream. The caller
     * takes the first point whose biome is real land (not beach, ocean or river).
     *
     * Args:
     *     frame
     *         The bent river frame.
     *     mouth
     *         The real mouth (for the river width).
     *
     * Returns:
     *     The sample points.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private List<Vec2> biomeSamplePoints(
            RiverFrame frame,
            RiverMouth mouth
    ) {
        double first = settings.num("placement.biome_sample_upstream");
        double last = settings.num("placement.biome_sample_upstream_max");
        double step = settings.num("placement.biome_sample_upstream_step");
        String[] banks = settings.text("placement.biome_sample_banks").split(",");
        List<Vec2> points = new ArrayList<>();

        for (double along = first; along <= last; along += step) {
            for (String bank : banks) {
                double across = mouth.width() / 2 + Double.parseDouble(bank.trim());
                Vec2 left = frame.toWorld(across, -along);
                Vec2 right = frame.toWorld(-across, -along);
                int leftHeight = sampler.groundHeight((int) Math.floor(left.x()), (int) Math.floor(left.z()));
                int rightHeight = sampler.groundHeight((int) Math.floor(right.x()), (int) Math.floor(right.z()));

                points.add(leftHeight >= rightHeight ? left : right);
                points.add(leftHeight >= rightHeight ? right : left);
            }
        }

        return points;
    }

    /**
     * Smooth the delta's heights (box blur over delta cells only), so channel and shore
     * outlines are smooth curves instead of block staircases.
     *
     * Args:
     *     top
     *         Heights (smoothed in place).
     *     source
     *         Which cells belong to the delta.
     *     width
     *         Raster width.
     *     depth
     *         Raster depth.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes top.
     *
     * Raises:
     *     None
     */
    private void smoothTops(
            float[] top,
            boolean[] source,
            int width,
            int depth
    ) {
        int passes = settings.integer("placement.smoothing_passes");

        for (int pass = 0; pass < passes; pass++) {
            float[] copy = top.clone();

            for (int row = 1; row < depth - 1; row++) {
                for (int column = 1; column < width - 1; column++) {
                    int index = row * width + column;

                    if (!source[index]) {
                        continue;
                    }

                    float sum = 0;
                    int count = 0;

                    for (int dz = -1; dz <= 1; dz++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            int other = index + dz * width + dx;

                            if (source[other]) {
                                sum += copy[other];
                                count++;
                            }
                        }
                    }

                    top[index] = sum / count;
                }
            }
        }
    }

    /**
     * Blend the delta into the real terrain around it by HEIGHT (in-game report 2026-11-03:
     * blending the terrain values directly made walls halfway through the fade).
     *
     * For every cell near the delta (and the delta's own partly-weighted cells, such as the
     * fading upstream channel) the real ground height R is sampled. The delta's own wish
     * for the cell (D: its height, a rising bank beside inland water, a falling sea floor) and
     * R are mixed: H = R + (D - R) * w. The fade width is wide enough to keep the slope
     * gentle: at least placement.fade_width, and |D - R| * 1.875 / placement.max_slope,
     * up to placement.fade_max (1.875 is the steepest point of the smootherstep curve).
     * The game then builds the surface at H; only in a thin outer band (blend weight) does it
     * cross back to the real terrain, where H is already about R.
     * Ring cells next to the delta's sea whose height ends near the water become sand
     * (Lithosphere-style shores continuing along the old coast).
     *
     * Args:
     *     source
     *         Delta cells.
     *     top
     *         Heights: the delta's wish in, the final height H out.
     *     kind
     *         0 land, 1 inland water, 2 sea (ring cells take the nearest delta cell's).
     *     surface
     *         Lab surfaces (shore ring cells become SAND).
     *     weight
     *         Height weights (ring cells are filled in).
     *     carveOnly
     *         Cells that may only lower the real terrain.
     *     realTop
     *         Real ground heights (filled in where sampled).
     *     blend
     *         How much the game uses the delta surface instead of the real terrain (filled in).
     *     field
     *         This delta's valley (real heights are read with it in place).
     *     boxX
     *         Raster west edge (block x).
     *     boxZ
     *         Raster north edge (block z).
     *     width
     *         Raster width.
     *     depth
     *         Raster depth.
     *     fade
     *         Smallest fade width in blocks.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes top, kind, surface, weight, carveOnly, realTop and blend.
     *
     * Raises:
     *     None
     */
    private void fadeRing(
            boolean[] source,
            float[] top,
            byte[] kind,
            byte[] surface,
            float[] weight,
            boolean[] carveOnly,
            float[] realTop,
            float[] blend,
            ValleyField field,
            int boxX,
            int boxZ,
            int width,
            int depth,
            int fade
    ) {
        int size = width * depth;
        float[] distance = new float[size];
        int[] nearest = new int[size];
        float straight = 1f;
        float diagonal = 1.4142135f;

        for (int index = 0; index < size; index++) {
            distance[index] = source[index] ? 0 : Float.MAX_VALUE;
            nearest[index] = source[index] ? index : -1;
        }

        int[][] forward = {{-1, -1}, {0, -1}, {1, -1}, {-1, 0}};
        int[][] backward = {{1, 1}, {0, 1}, {-1, 1}, {1, 0}};

        for (int pass = 0; pass < 2; pass++) {
            for (int row = 0; row < depth; row++) {
                for (int column = 0; column < width; column++) {
                    relax(distance, nearest, width, depth, column, row, forward, straight, diagonal);
                }
            }

            for (int row = depth - 1; row >= 0; row--) {
                for (int column = width - 1; column >= 0; column--) {
                    relax(distance, nearest, width, depth, column, row, backward, straight, diagonal);
                }
            }
        }

        float bank = settings.integer("placement.water_top_y");
        float seaSlope = (float) settings.num("placement.sea_fade_slope");
        float bankRise = (float) settings.num("placement.bank_fade_rise");
        double edgeAmount = settings.num("placement.fade_edge_noise");
        double edgeScale = settings.num("placement.fade_edge_noise_scale");
        double fadeMax = settings.num("placement.fade_max");
        double widthPerBlock = 1.875 / settings.num("placement.max_slope");
        double blendBand = settings.num("placement.blend_band");
        double sandBelow = settings.num("placement.ring_sand_below");
        double sandAbove = settings.num("placement.ring_sand_above");
        net.lithodeltas.delta.ValueNoise edgeNoise =
                new net.lithodeltas.delta.ValueNoise(settings.integer("placement.sea_floor_noise_seed") + 17);
        double noiseScale = settings.num("placement.sea_floor_noise_scale");
        double noiseAmount = settings.num("placement.sea_floor_noise");
        net.lithodeltas.delta.ValueNoise floorNoise =
                new net.lithodeltas.delta.ValueNoise(settings.integer("placement.sea_floor_noise_seed"));
        boolean[] needed = new boolean[size];

        for (int index = 0; index < size; index++) {
            boolean ring = !source[index] && nearest[index] >= 0 && distance[index] < fadeMax + edgeAmount;
            boolean partial = source[index] && weight[index] < 1;
            needed[index] = ring || partial;
        }

        sampleRealHeights(needed, realTop, field, boxX, boxZ, width, depth);

        for (int index = 0; index < size; index++) {
            if (source[index]) {
                if (weight[index] < 1) {
                    top[index] = realTop[index] + (top[index] - realTop[index]) * weight[index];
                    blend[index] = (float) smooth(Math.min(1, weight[index] / blendBand));
                } else {
                    blend[index] = 1;
                }

                continue;
            }

            if (!needed[index]) {
                continue;
            }

            int from = nearest[index];
            float wish;

            if (kind[from] == 1) {
                wish = bank + distance[index] * bankRise;
            } else if (kind[from] == 2 && realTop[index] >= bank) {
                continue;
            } else if (kind[from] == 2) {
                double roughness = floorNoise.fbm2(index % width, index / width, noiseScale, 2);
                wish = (float) (top[from] - distance[index] * seaSlope + roughness * noiseAmount);
                wish = Math.max(wish, realTop[index]);
            } else {
                wish = top[from];
            }

            double span = Math.min(fadeMax, Math.max(fade, Math.abs(wish - realTop[index]) * widthPerBlock));
            double wobble = edgeNoise.fbm2(index % width + 0.5, index / width + 0.5, edgeScale, 2) * edgeAmount;
            double t = 1 - Math.max(0, distance[index] + wobble) / span;

            if (t <= 0) {
                continue;
            }

            double w = smooth(t) * weight[from];
            weight[index] = (float) w;
            kind[index] = kind[from];
            carveOnly[index] = kind[from] == 1 || carveOnly[from];
            top[index] = (float) (realTop[index] + (wish - realTop[index]) * w);
            blend[index] = (float) smooth(Math.min(1, w / blendBand));

            boolean shore = kind[from] == 2 && top[index] >= bank - sandBelow && top[index] <= bank + sandAbove;

            if (shore) {
                surface[index] = TerrainMap.SAND;
            }
        }

        smoothRing(source, top, blend, width, depth);
    }

    /**
     * Smooth the fade's heights and blend weights (box blur over fade cells, delta cells held
     * fixed). Where the nearest delta cell switches from one part of the delta to another, the
     * fade's wished heights jump; unsmoothed this left straight walls of a few blocks along
     * those seams (2026-11-03 headless test).
     *
     * Args:
     *     source
     *         Delta cells (kept as they are).
     *     top
     *         Heights (fade cells smoothed).
     *     blend
     *         Blend weights (fade cells smoothed).
     *     width
     *         Raster width.
     *     depth
     *         Raster depth.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes top and blend.
     *
     * Raises:
     *     None
     */
    private void smoothRing(
            boolean[] source,
            float[] top,
            float[] blend,
            int width,
            int depth
    ) {
        int radius = settings.integer("placement.ring_smoothing_radius");

        for (int pass = 0; pass < settings.integer("placement.ring_smoothing_passes"); pass++) {
            for (float[] values : new float[][]{top, blend}) {
                float[] copy = values.clone();
                float[] rows = new float[values.length];

                for (int row = 0; row < depth; row++) {
                    for (int column = 0; column < width; column++) {
                        float sum = 0;
                        int count = 0;

                        for (int d = -radius; d <= radius; d++) {
                            int other = column + d;

                            if (other >= 0 && other < width && blend[row * width + other] > 0) {
                                sum += copy[row * width + other];
                                count++;
                            }
                        }

                        rows[row * width + column] = count == 0 ? copy[row * width + column] : sum / count;
                    }
                }

                for (int row = 0; row < depth; row++) {
                    for (int column = 0; column < width; column++) {
                        int index = row * width + column;

                        if (source[index] || blend[index] <= 0) {
                            continue;
                        }

                        float sum = 0;
                        int count = 0;

                        for (int d = -radius; d <= radius; d++) {
                            int other = row + d;

                            if (other >= 0 && other < depth && blend[other * width + column] > 0) {
                                sum += rows[other * width + column];
                                count++;
                            }
                        }

                        values[index] = count == 0 ? values[index] : sum / count;
                    }
                }
            }
        }
    }

    /**
     * The valley this delta asks the world's own terrain for: full strength on the delta and
     * within placement.valley_inner blocks of it, then falling smoothly to 0 over
     * placement.valley_width blocks (with placement.fade_edge_noise of irregularity), so
     * Lithosphere shapes the land down to the delta with its own valley slopes and no coastal
     * cliffs (they are switched off inside river valleys).
     *
     * Args:
     *     source
     *         Delta cells.
     *     width
     *         Raster width.
     *     depth
     *         Raster depth.
     *
     * Returns:
     *     Valley strength per cell.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private float[] valleyField(
            boolean[] source,
            int width,
            int depth
    ) {
        float[] distance = net.lithodeltas.delta.DistanceField.compute(source, width, depth);
        double inner = settings.num("placement.valley_inner");
        double span = settings.num("placement.valley_width");
        double edgeAmount = settings.num("placement.fade_edge_noise");
        double edgeScale = settings.num("placement.fade_edge_noise_scale");
        net.lithodeltas.delta.ValueNoise edgeNoise =
                new net.lithodeltas.delta.ValueNoise(settings.integer("placement.sea_floor_noise_seed") + 31);
        float[] valley = new float[distance.length];
        double power = settings.num("placement.valley_power");

        for (int index = 0; index < distance.length; index++) {
            double wobble = edgeNoise.fbm2(index % width + 0.5, index / width + 0.5, edgeScale, 2) * edgeAmount;
            double t = 1 - Math.max(0, distance[index] - inner + wobble) / span;

            valley[index] = (float) Math.pow(smooth(Math.max(0, Math.min(1, t))), power);
        }

        return valley;
    }

    /**
     * Smootherstep: 0 at 0, 1 at 1, flat at both ends.
     *
     * Args:
     *     t
     *         Value in 0..1.
     *
     * Returns:
     *     The eased value.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static double smooth(
            double t
    ) {
        return t * t * t * (t * (t * 6 - 15) + 10);
    }

    /**
     * Sample the real ground height on a coarse grid (placement.real_height_step) around the
     * needed cells, in parallel, and interpolate it to every needed cell.
     *
     * Args:
     *     needed
     *         Cells that need the real height.
     *     realTop
     *         Output heights.
     *     field
     *         This delta's valley.
     *     boxX
     *         Raster west edge.
     *     boxZ
     *         Raster north edge.
     *     width
     *         Raster width.
     *     depth
     *         Raster depth.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes realTop.
     *
     * Raises:
     *     None
     */
    private void sampleRealHeights(
            boolean[] needed,
            float[] realTop,
            ValleyField field,
            int boxX,
            int boxZ,
            int width,
            int depth
    ) {
        int step = settings.integer("placement.real_height_step");
        int columns = width / step + 2;
        int rows = depth / step + 2;
        boolean[] node = new boolean[columns * rows];

        for (int index = 0; index < needed.length; index++) {
            if (!needed[index]) {
                continue;
            }

            int column = (index % width) / step;
            int row = (index / width) / step;

            node[row * columns + column] = true;
            node[row * columns + column + 1] = true;
            node[(row + 1) * columns + column] = true;
            node[(row + 1) * columns + column + 1] = true;
        }

        float[] height = new float[columns * rows];
        java.util.stream.IntStream.range(0, columns * rows).parallel().forEach(nodeIndex -> {
            if (node[nodeIndex]) {
                int x = boxX + (nodeIndex % columns) * step;
                int z = boxZ + (nodeIndex / columns) * step;
                height[nodeIndex] = sampler.groundHeight(x, z, field);
            }
        });

        for (int index = 0; index < needed.length; index++) {
            if (!needed[index]) {
                continue;
            }

            double gx = (double) (index % width) / step;
            double gz = (double) (index / width) / step;
            int column = (int) gx;
            int row = (int) gz;
            double fx = gx - column;
            double fz = gz - row;
            double north = height[row * columns + column] * (1 - fx) + height[row * columns + column + 1] * fx;
            double south = height[(row + 1) * columns + column] * (1 - fx) + height[(row + 1) * columns + column + 1] * fx;

            realTop[index] = (float) (north * (1 - fz) + south * fz);
        }
    }

    /**
     * One chamfer step: take a shorter distance (and its nearest delta cell) from the
     * already visited neighbours.
     *
     * Args:
     *     distance
     *         Distances.
     *     nearest
     *         Nearest delta cell per cell.
     *     width
     *         Raster width.
     *     depth
     *         Raster depth.
     *     column
     *         Cell column.
     *     row
     *         Cell row.
     *     steps
     *         Neighbour offsets to look at.
     *     straight
     *         Cost of a side step.
     *     diagonal
     *         Cost of a diagonal step.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes distance and nearest.
     *
     * Raises:
     *     None
     */
    private static void relax(
            float[] distance,
            int[] nearest,
            int width,
            int depth,
            int column,
            int row,
            int[][] steps,
            float straight,
            float diagonal
    ) {
        int index = row * width + column;

        for (int[] step : steps) {
            int otherColumn = column + step[0];
            int otherRow = row + step[1];

            if (otherColumn < 0 || otherRow < 0 || otherColumn >= width || otherRow >= depth) {
                continue;
            }

            int other = otherRow * width + otherColumn;
            float cost = step[0] != 0 && step[1] != 0 ? diagonal : straight;

            if (distance[other] + cost < distance[index]) {
                distance[index] = distance[other] + cost;
                nearest[index] = nearest[other];
            }
        }
    }

    /**
     * The bent frame: lab (across, along) coordinates to world positions.
     */
    private static final class RiverFrame {

        private final List<Vec2> line;
        private final double[] arc;
        private final Vec2 mouthTangent;
        /** Per point: direction toward the sea, averaged over its two segments. */
        private final Vec2[] tangents;

        /**
         * Build the frame from a center line.
         *
         * Args:
         *     line
         *         Center line from the mouth upstream.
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
        RiverFrame(
                List<Vec2> line
        ) {
            this.line = line;
            this.arc = new double[line.size()];

            for (int index = 1; index < line.size(); index++) {
                arc[index] = arc[index - 1] + line.get(index).distance(line.get(index - 1));
            }

            this.tangents = new Vec2[line.size()];

            for (int index = 0; index < line.size(); index++) {
                Vec2 before = line.get(Math.max(0, index - 1));
                Vec2 after = line.get(Math.min(line.size() - 1, index + 1));
                tangents[index] = before.sub(after).normalized();
            }

            this.mouthTangent = tangents[0];
        }

        /**
         * World position of a lab point.
         *
         * Args:
         *     across
         *         Lab x (across the river; positive = to the river's left when facing the sea).
         *     along
         *         Lab z (negative = upstream, positive = out to sea).
         *
         * Returns:
         *     The world position.
         *
         * Side effects:
         *     None
         *
         * Raises:
         *     None
         */
        Vec2 toWorld(
                double across,
                double along
        ) {
            if (along >= 0) {
                Vec2 normal = new Vec2(-mouthTangent.z(), mouthTangent.x());

                return line.get(0).add(mouthTangent.scale(along)).add(normal.scale(across));
            }

            double distance = -along;
            int last = line.size() - 1;

            if (distance >= arc[last]) {
                Vec2 tangent = line.get(last - 1).sub(line.get(last)).normalized();
                Vec2 normal = new Vec2(-tangent.z(), tangent.x());
                Vec2 base = line.get(last).sub(tangent.scale(distance - arc[last]));

                return base.add(normal.scale(across));
            }

            int segment = 0;

            while (segment < last - 1 && arc[segment + 1] < distance) {
                segment++;
            }

            double t = (distance - arc[segment]) / Math.max(1e-9, arc[segment + 1] - arc[segment]);
            Vec2 base = Vec2.lerp(line.get(segment), line.get(segment + 1), t);
            // Directions blend smoothly between points, so the frame does not open wedges
            // (gaps) or fold over at the points.
            Vec2 tangent = Vec2.lerp(tangents[segment], tangents[segment + 1], t).normalized();
            Vec2 normal = new Vec2(-tangent.z(), tangent.x());

            return base.add(normal.scale(across));
        }
    }
}

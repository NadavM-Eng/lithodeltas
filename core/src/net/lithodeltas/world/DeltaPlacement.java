package net.lithodeltas.world;

import java.util.ArrayDeque;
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
            int from = Math.max(0, index - half);
            int to = Math.min(line.size() - 1, index + half);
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
     * Args:
     *     map
     *         The lab delta.
     *     frame
     *         The bent river frame.
     *     shift
     *         Coast shift per lab column.
     *
     * Returns:
     *     Entries {world x, world z, top y, land 1/0}.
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
        double upstreamKeep = settings.num("placement.upstream_channel_keep");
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
                boolean water = map.isWater(index);
                boolean channel = (surface == TerrainMap.CHANNEL || surface == TerrainMap.POND)
                        && (deltaRegion || toDelta[index] <= upstreamKeep);
                boolean shelf = surface == TerrainMap.SEA && map.height[index] >= -shelfDepth
                        && toDelta[index] <= shelfDistance;

                if (!deltaRegion && !channel && !shelf) {
                    continue;
                }

                int height = map.height[index];
                int top = water ? waterTop + height : waterTop + Math.max(0, height + landOffset);

                for (int sz = 0; sz < supersample; sz++) {
                    for (int sx = 0; sx < supersample; sx++) {
                        double lateral = map.worldX(column) - 0.5 + (sx + 0.5) / supersample;
                        double along = map.worldZ(row) - 0.5 + (sz + 0.5) / supersample + shift[column];
                        Vec2 world = frame.toWorld(lateral, along);
                        cells.add(new double[]{world.x(), world.z(), top, water ? 0 : 1});
                    }
                }
            }
        }

        return cells;
    }

    /**
     * Put the mapped cells on a block grid and add the fade ring around them.
     *
     * Args:
     *     cells
     *         Mapped cells {x, z, top, land}.
     *     mouth
     *         The real mouth (for the land biome sample).
     *     frame
     *         The bent river frame.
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

        int boxX = (int) Math.floor(minX) - fade - 1;
        int boxZ = (int) Math.floor(minZ) - fade - 1;
        int width = (int) Math.ceil(maxX) - boxX + fade + 2;
        int depth = (int) Math.ceil(maxZ) - boxZ + fade + 2;
        float[] weight = new float[width * depth];
        short[] top = new short[width * depth];
        boolean[] land = new boolean[width * depth];
        int[] distance = new int[width * depth];
        java.util.Arrays.fill(distance, Integer.MAX_VALUE);
        ArrayDeque<Integer> queue = new ArrayDeque<>();

        for (double[] cell : cells) {
            int column = (int) Math.floor(cell[0]) - boxX;
            int row = (int) Math.floor(cell[1]) - boxZ;
            int index = row * width + column;

            if (distance[index] != 0) {
                distance[index] = 0;
                queue.add(index);
            }

            top[index] = (short) cell[2];
            land[index] = land[index] || cell[3] > 0;
            weight[index] = 1;
        }

        spreadFade(queue, distance, top, weight, width, depth, fade);

        Vec2 upstream = frame.toWorld(0, -settings.num("placement.biome_sample_upstream"));
        double landContinents = sampler.continents(upstream.x(), upstream.z());

        return new DeltaRaster(boxX, boxZ, width, depth, weight, top, land, landContinents);
    }

    /**
     * Grow the fade ring outward from the delta cells: each ring cell takes the height of
     * the nearest delta cell and a weight falling smoothly from 1 to 0 over fade blocks.
     *
     * Args:
     *     queue
     *         Delta cell indexes (distance 0) to start from.
     *     distance
     *         Steps from the nearest delta cell (filled in).
     *     top
     *         Heights (ring cells are filled in).
     *     weight
     *         Weights (ring cells are filled in).
     *     width
     *         Raster width.
     *     depth
     *         Raster depth.
     *     fade
     *         Fade width in blocks.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes distance, top and weight.
     *
     * Raises:
     *     None
     */
    private static void spreadFade(
            ArrayDeque<Integer> queue,
            int[] distance,
            short[] top,
            float[] weight,
            int width,
            int depth,
            int fade
    ) {
        int[] stepColumn = {1, -1, 0, 0};
        int[] stepRow = {0, 0, 1, -1};

        while (!queue.isEmpty()) {
            int index = queue.poll();
            int column = index % width;
            int row = index / width;

            if (distance[index] >= fade) {
                continue;
            }

            for (int direction = 0; direction < 4; direction++) {
                int nextColumn = column + stepColumn[direction];
                int nextRow = row + stepRow[direction];

                if (nextColumn < 0 || nextRow < 0 || nextColumn >= width || nextRow >= depth) {
                    continue;
                }

                int next = nextRow * width + nextColumn;

                if (distance[next] <= distance[index] + 1) {
                    continue;
                }

                distance[next] = distance[index] + 1;
                top[next] = top[index];
                double t = 1 - (double) distance[next] / fade;
                weight[next] = (float) (t * t * (3 - 2 * t));
                queue.add(next);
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

            this.mouthTangent = line.get(0).sub(line.get(Math.min(2, line.size() - 1))).normalized();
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
            Vec2 tangent = line.get(segment).sub(line.get(segment + 1)).normalized();
            Vec2 normal = new Vec2(-tangent.z(), tangent.x());

            return base.add(normal.scale(across));
        }
    }
}

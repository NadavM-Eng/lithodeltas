package net.lithodeltas.world;

import java.util.ArrayList;
import java.util.List;

import net.lithodeltas.delta.DeltaSettings;
import net.lithodeltas.delta.Vec2;

/**
 * Finds river mouths (where a river's center line reaches the sea) from terrain noise only.
 *
 * Steps:
 *     1. Scan a grid: cells where the rivers noise changes sign hold a river center line.
 *     2. River cells on land that touch river cells at sea are mouth candidates; close
 *        candidates are grouped.
 *     3. From each group, follow the river's center line upstream and seaward, and take
 *        the point where it crosses the coast.
 *     4. Measure the river direction, the sea direction and the river width there.
 *     5. Drop rivers narrower than mouths.min_river_width and repeated mouths.
 */
public final class MouthFinder {

    private final TerrainSampler sampler;
    private final DeltaSettings settings;

    /**
     * Create a finder.
     *
     * Args:
     *     sampler
     *         Reads the world's rivers and continents noise.
     *     settings
     *         The mouths.* settings.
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
    public MouthFinder(
            TerrainSampler sampler,
            DeltaSettings settings
    ) {
        this.sampler = sampler;
        this.settings = settings;
    }

    /**
     * Find every river mouth whose coast crossing lies inside an area.
     *
     * Args:
     *     minX
     *         West edge of the area (block x).
     *     minZ
     *         North edge of the area (block z).
     *     maxX
     *         East edge of the area (block x).
     *     maxZ
     *         South edge of the area (block z).
     *
     * Returns:
     *     The mouths found, at least mouths.min_river_width wide.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public List<RiverMouth> find(
            int minX,
            int minZ,
            int maxX,
            int maxZ
    ) {
        List<Vec2> candidates = scanCandidates(minX, minZ, maxX, maxZ);
        List<Vec2> groups = group(candidates, settings.num("mouths.cluster_radius"));
        List<RiverMouth> mouths = new ArrayList<>();

        for (Vec2 start : groups) {
            RiverMouth mouth = measure(start);

            if (mouth == null) {
                continue;
            }

            boolean inside = mouth.coast().x() >= minX && mouth.coast().x() < maxX
                    && mouth.coast().z() >= minZ && mouth.coast().z() < maxZ;
            boolean wideEnough = mouth.width() >= settings.num("mouths.min_river_width");

            if (inside && wideEnough && !isRepeat(mouth, mouths)) {
                mouths.add(mouth);
            }
        }

        return mouths;
    }

    /**
     * Scan the area on a grid and collect river cells on land that touch river cells at sea.
     *
     * Args:
     *     minX
     *         West edge.
     *     minZ
     *         North edge.
     *     maxX
     *         East edge.
     *     maxZ
     *         South edge.
     *
     * Returns:
     *     Candidate points (cell centers).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private List<Vec2> scanCandidates(
            int minX,
            int minZ,
            int maxX,
            int maxZ
    ) {
        int step = settings.integer("mouths.scan_step");
        double coast = settings.num("mouths.coast_threshold");
        int columns = (maxX - minX) / step + 2;
        int rows = (maxZ - minZ) / step + 2;
        double[] river = new double[columns * rows];
        double[] land = new double[columns * rows];

        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                double x = minX + column * step;
                double z = minZ + row * step;

                river[row * columns + column] = sampler.river(x, z);
                land[row * columns + column] = Double.NaN;
            }
        }

        int cellColumns = columns - 1;
        int cellRows = rows - 1;
        byte[] cell = new byte[cellColumns * cellRows];

        for (int row = 0; row < cellRows; row++) {
            for (int column = 0; column < cellColumns; column++) {
                int corner = row * columns + column;
                double a = river[corner];
                double b = river[corner + 1];
                double c = river[corner + columns];
                double d = river[corner + columns + 1];
                boolean crosses = Math.min(Math.min(a, b), Math.min(c, d)) <= 0
                        && Math.max(Math.max(a, b), Math.max(c, d)) >= 0;

                if (!crosses) {
                    continue;
                }

                // Continents are only needed where a river crosses (most of the area has none),
                // so they are computed on demand.
                double average = (landAt(land, corner, columns, minX, minZ, step)
                        + landAt(land, corner + 1, columns, minX, minZ, step)
                        + landAt(land, corner + columns, columns, minX, minZ, step)
                        + landAt(land, corner + columns + 1, columns, minX, minZ, step)) / 4;
                cell[row * cellColumns + column] = (byte) (average > coast ? 2 : 1);
            }
        }

        List<Vec2> candidates = new ArrayList<>();

        for (int row = 1; row < cellRows - 1; row++) {
            for (int column = 1; column < cellColumns - 1; column++) {
                if (cell[row * cellColumns + column] != 2) {
                    continue;
                }

                if (touchesSeaRiver(cell, cellColumns, column, row)) {
                    candidates.add(new Vec2(minX + (column + 0.5) * step, minZ + (row + 0.5) * step));
                }
            }
        }

        return candidates;
    }

    /**
     * The continents value at a grid corner, computed the first time it is needed.
     *
     * Args:
     *     land
     *         Grid of continents values (NaN = not computed yet).
     *     corner
     *         Grid index.
     *     columns
     *         Grid points per row.
     *     minX
     *         Grid west edge.
     *     minZ
     *         Grid north edge.
     *     step
     *         Grid spacing in blocks.
     *
     * Returns:
     *     The value.
     *
     * Side effects:
     *     Stores the value in the grid.
     *
     * Raises:
     *     None
     */
    private double landAt(
            double[] land,
            int corner,
            int columns,
            int minX,
            int minZ,
            int step
    ) {
        if (Double.isNaN(land[corner])) {
            land[corner] = sampler.continents(minX + (corner % columns) * step, minZ + (corner / columns) * step);
        }

        return land[corner];
    }

    /**
     * Whether a land river cell has a sea river cell among its 8 neighbours.
     *
     * Args:
     *     cell
     *         Cell codes: 0 no river, 1 river at sea, 2 river on land.
     *     cellColumns
     *         Cells per row.
     *     column
     *         Cell column.
     *     row
     *         Cell row.
     *
     * Returns:
     *     True if a neighbour is a river cell at sea.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static boolean touchesSeaRiver(
            byte[] cell,
            int cellColumns,
            int column,
            int row
    ) {
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (cell[(row + dz) * cellColumns + column + dx] == 1) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Group points that lie within a radius of the group's first point.
     *
     * Args:
     *     points
     *         Points to group.
     *     radius
     *         Grouping radius in blocks.
     *
     * Returns:
     *     The average point of each group.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static List<Vec2> group(
            List<Vec2> points,
            double radius
    ) {
        List<Vec2> centers = new ArrayList<>();
        boolean[] used = new boolean[points.size()];

        for (int first = 0; first < points.size(); first++) {
            if (used[first]) {
                continue;
            }

            double sumX = 0;
            double sumZ = 0;
            int count = 0;

            for (int other = first; other < points.size(); other++) {
                if (!used[other] && points.get(first).distance(points.get(other)) <= radius) {
                    used[other] = true;
                    sumX += points.get(other).x();
                    sumZ += points.get(other).z();
                    count++;
                }
            }

            centers.add(new Vec2(sumX / count, sumZ / count));
        }

        return centers;
    }

    /**
     * Follow the river's center line from a candidate and measure the mouth.
     *
     * Args:
     *     start
     *         Candidate point near a mouth.
     *
     * Returns:
     *     The measured mouth, or null when the center line never crosses the coast.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private RiverMouth measure(
            Vec2 start
    ) {
        Vec2 snapped = snapToCenterLine(start);
        Vec2 inland = upstreamTangent(snapped);

        if (inland == null) {
            return null;
        }

        double step = settings.num("mouths.trace_step");
        List<Vec2> upstream = trace(snapped, inland, settings.num("mouths.trace_upstream"));
        List<Vec2> seaward = trace(snapped, inland.scale(-1), settings.num("mouths.direction_distance"));
        List<Vec2> line = new ArrayList<>();

        for (int index = seaward.size() - 1; index >= 1; index--) {
            line.add(seaward.get(index));
        }

        line.addAll(upstream);

        int coastIndex = coastCrossing(line);

        if (coastIndex < 0) {
            return null;
        }

        coastIndex = refineWithBanks(line, coastIndex);
        Vec2 coast = line.get(coastIndex);
        double width = averageWidth(line, coastIndex, step);
        boolean bay = false;

        if (width <= settings.num("mouths.max_river_width") && !staysNarrow(line, coastIndex, step, width)) {
            // The river opens into a bay, lagoon or strait before the noise coast: the delta
            // goes where the narrow river really ends and grows out into that water.
            coastIndex = riverEnd(line, coastIndex, step, width);

            if (coastIndex < 0) {
                return null;
            }

            width = averageWidth(line, coastIndex, step);
            bay = true;
        }

        Vec2 position = line.get(coastIndex);
        int upstreamSteps = (int) Math.round(settings.num("mouths.direction_distance") / step);
        Vec2 upstreamPoint = line.get(Math.min(line.size() - 1, coastIndex + upstreamSteps));
        Vec2 riverDirection = position.sub(upstreamPoint).normalized();
        Vec2 seaDirection = bay ? riverDirection : seaDirection(position);
        double alignment = riverDirection.x() * seaDirection.x() + riverDirection.z() * seaDirection.z();

        if (alignment < settings.num("mouths.min_entry_alignment")) {
            return null;
        }

        if (!bay && !staysInland(line, coastIndex, step)) {
            return null;
        }

        if (width > settings.num("mouths.max_river_width") || !isRiverChannel(line, coastIndex, step)
                || !hasLandBanks(line, coastIndex, step, width) || !staysNarrow(line, coastIndex, step, width)) {
            return null;
        }

        List<Vec2> centerLine = new ArrayList<>(line.subList(coastIndex, line.size()));

        return new RiverMouth(position, riverDirection, seaDirection, width, centerLine, coast);
    }

    /**
     * Move a point onto the nearest place where the rivers noise is zero.
     *
     * Args:
     *     point
     *         Starting point.
     *
     * Returns:
     *     A point on (or very close to) the river's center line.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private Vec2 snapToCenterLine(
            Vec2 point
    ) {
        Vec2 current = point;

        for (int iteration = 0; iteration < 4; iteration++) {
            Vec2 gradient = riverGradient(current);
            double squared = gradient.x() * gradient.x() + gradient.z() * gradient.z();

            if (squared < 1e-12) {
                return current;
            }

            double value = sampler.river(current.x(), current.z());
            current = current.sub(gradient.scale(value / squared));
        }

        return current;
    }

    /**
     * The direction along the center line that leads inland (continents value rising).
     *
     * Args:
     *     point
     *         A point on the center line.
     *
     * Returns:
     *     Unit vector pointing upstream, or null if the noise is flat here.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private Vec2 upstreamTangent(
            Vec2 point
    ) {
        Vec2 gradient = riverGradient(point);

        if (gradient.length() < 1e-9) {
            return null;
        }

        Vec2 tangent = gradient.perpendicular().normalized();
        double probe = settings.num("mouths.direction_distance") / 4;
        double ahead = sampler.continents(point.x() + tangent.x() * probe, point.z() + tangent.z() * probe);
        double behind = sampler.continents(point.x() - tangent.x() * probe, point.z() - tangent.z() * probe);

        return ahead >= behind ? tangent : tangent.scale(-1);
    }

    /**
     * Walk along the center line in one direction.
     *
     * Args:
     *     start
     *         Point on the center line.
     *     direction
     *         Unit vector to start walking in.
     *     length
     *         How far to walk in blocks.
     *
     * Returns:
     *     The visited points, starting with start.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private List<Vec2> trace(
            Vec2 start,
            Vec2 direction,
            double length
    ) {
        double step = settings.num("mouths.trace_step");
        List<Vec2> points = new ArrayList<>();
        Vec2 current = start;
        Vec2 heading = direction;
        points.add(current);

        for (double walked = 0; walked < length; walked += step) {
            Vec2 next = snapToCenterLine(current.add(heading.scale(step)));
            Vec2 tangent = riverGradient(next).perpendicular().normalized();

            if (tangent.x() * heading.x() + tangent.z() * heading.z() < 0) {
                tangent = tangent.scale(-1);
            }

            heading = tangent;
            current = next;
            points.add(current);
        }

        return points;
    }

    /**
     * Index of the first point (from the sea end) that is on land.
     *
     * Args:
     *     line
     *         Center line points ordered from sea to inland.
     *
     * Returns:
     *     Index of the coast crossing, or -1 if the line is all land or all sea.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private int coastCrossing(
            List<Vec2> line
    ) {
        double coast = settings.num("mouths.coast_threshold");
        boolean sawSea = false;

        for (int index = 0; index < line.size(); index++) {
            Vec2 point = line.get(index);
            boolean land = sampler.continents(point.x(), point.z()) > coast;

            if (!land) {
                sawSea = true;
            }

            if (land && sawSea) {
                return index;
            }
        }

        return -1;
    }

    /**
     * Where the narrow river ends when it opens into a bay, lagoon or strait: the furthest
     * downstream point (searching up to mouths.bay_search blocks upstream of the noise coast)
     * whose own water is still narrow and from which the river stays narrow upstream.
     *
     * Args:
     *     line
     *         Center line (index 0 at sea).
     *     coastIndex
     *         Index of the noise coast crossing.
     *     step
     *         Distance between line points.
     *     width
     *         River width.
     *
     * Returns:
     *     The new mouth index, or -1 if the river is never narrow (no river, just sea).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private int riverEnd(
            List<Vec2> line,
            int coastIndex,
            double step,
            double width
    ) {
        int last = Math.min(line.size() - 2, coastIndex + (int) Math.round(settings.num("mouths.bay_search") / step));
        int every = Math.max(1, (int) Math.round(settings.num("mouths.bay_step") / step));
        double limit = width * settings.num("mouths.water_width_max_ratio");

        for (int index = coastIndex + every; index <= last; index += every) {
            if (waterAcross(line, index, limit) <= limit && staysNarrow(line, index, step, width)) {
                return index;
            }
        }

        return -1;
    }

    /**
     * Width of the water across the river at a center line point (ground below land_min_y),
     * measured to both sides, stopping once it passes limit.
     *
     * Args:
     *     line
     *         Center line.
     *     index
     *         Point index.
     *     limit
     *         Stop measuring beyond this (blocks).
     *
     * Returns:
     *     The water width in blocks (a little over limit when wider).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private double waterAcross(
            List<Vec2> line,
            int index,
            double limit
    ) {
        int landMinY = settings.integer("mouths.land_min_y");
        int probe = settings.integer("mouths.water_width_step");
        Vec2 point = line.get(index);
        Vec2 across = line.get(index + 1).sub(point).normalized().perpendicular();
        double water = 0;

        for (int side = -1; side <= 1 && water <= limit; side += 2) {
            for (double reach = 0; reach <= limit; reach += probe) {
                Vec2 at = point.add(across.scale(side * reach));

                if (sampler.groundHeight((int) Math.floor(at.x()), (int) Math.floor(at.z())) >= landMinY) {
                    break;
                }

                water += probe;
            }
        }

        return water;
    }

    /**
     * Whether the water just upstream of the mouth is a river and not a bay, strait or sea
     * arm: at each distance in water_width_distances (blocks upstream of the coast) the
     * water across the river (ground below land_min_y, measured to both sides) may be at most
     * water_width_max_ratio times the river width; at most water_width_max_wide distances may
     * be wider.
     *
     * Args:
     *     line
     *         Center line (index 0 at sea).
     *     coastIndex
     *         Index of the coast crossing.
     *     step
     *         Distance between line points.
     *     width
     *         River width.
     *
     * Returns:
     *     True if the river stays narrow.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private boolean staysNarrow(
            List<Vec2> line,
            int coastIndex,
            double step,
            double width
    ) {
        double limit = width * settings.num("mouths.water_width_max_ratio");
        int wide = 0;

        for (String text : settings.text("mouths.water_width_distances").split(",")) {
            int index = coastIndex + (int) Math.round(Double.parseDouble(text.trim()) / step);

            if (index + 1 >= line.size()) {
                return false;
            }

            double water = waterAcross(line, index, limit);

            if (water > limit) {
                wide++;
            }
        }

        return wide <= settings.integer("mouths.water_width_max_wide");
    }

    /**
     * Whether the river has dry land on both sides just upstream of the coast (a real river
     * mouth, not a channel through open sea, a lagoon or a sandbank). At each of
     * mouths.bank_check_distances, the ground beside each bank (river half width plus
     * mouths.bank_land_offset) is checked; each side needs land at mouths.bank_land_min of them.
     *
     * Args:
     *     line
     *         Center line from upstream to the sea.
     *     coastIndex
     *         Index of the coast crossing.
     *     step
     *         Spacing of the line points in blocks.
     *     width
     *         River width.
     *
     * Returns:
     *     True if both sides have enough land.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private boolean hasLandBanks(
            List<Vec2> line,
            int coastIndex,
            double step,
            double width
    ) {
        int landMinY = settings.integer("mouths.land_min_y");
        double offset = width / 2 + settings.num("mouths.bank_land_offset");
        int needed = settings.integer("mouths.bank_land_min");
        int left = 0;
        int right = 0;

        for (String text : settings.text("mouths.bank_check_distances").split(",")) {
            int index = coastIndex + (int) Math.round(Double.parseDouble(text.trim()) / step);

            if (index + 1 >= line.size()) {
                return false;
            }

            Vec2 point = line.get(index);
            Vec2 across = line.get(index + 1).sub(point).normalized().perpendicular().scale(offset);
            Vec2 a = point.add(across);
            Vec2 b = point.sub(across);

            left += sampler.groundHeight((int) Math.floor(a.x()), (int) Math.floor(a.z())) >= landMinY ? 1 : 0;
            right += sampler.groundHeight((int) Math.floor(b.x()), (int) Math.floor(b.z())) >= landMinY ? 1 : 0;
        }

        return left >= needed && right >= needed;
    }

    /**
     * Whether there really is a river channel upstream of the mouth: the exact ground on the
     * center line is below the water surface at each of the mouths.channel_check_distances
     * (blocks upstream). Rejects places where the rivers noise crosses the coast but no river
     * was carved (2026-11-03 in-game report: a delta "not coming from a river").
     *
     * Args:
     *     line
     *         Center line points ordered from sea to inland.
     *     coastIndex
     *         Index of the mouth in line.
     *     step
     *         Spacing between line points in blocks.
     *
     * Returns:
     *     True if every checked point is under water.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private boolean isRiverChannel(
            List<Vec2> line,
            int coastIndex,
            double step
    ) {
        int landMinY = settings.integer("mouths.land_min_y");

        for (String text : settings.text("mouths.channel_check_distances").split(",")) {
            int index = coastIndex + (int) Math.round(Double.parseDouble(text.trim()) / step);

            if (index >= line.size()) {
                return false;
            }

            Vec2 point = line.get(index);

            if (sampler.groundHeight((int) Math.floor(point.x()), (int) Math.floor(point.z())) >= landMinY) {
                return false;
            }
        }

        return true;
    }

    /**
     * Whether the river runs over land for mouths.min_inland_length blocks upstream of the
     * mouth (rivers that hug the coast or cross a thin spit are not delta sites).
     *
     * Args:
     *     line
     *         Center line points ordered from sea to inland.
     *     coastIndex
     *         Index of the mouth in line.
     *     step
     *         Spacing between line points in blocks.
     *
     * Returns:
     *     True if every point in that stretch is land.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private boolean staysInland(
            List<Vec2> line,
            int coastIndex,
            double step
    ) {
        double coast = settings.num("mouths.coast_threshold");
        int last = coastIndex + (int) Math.round(settings.num("mouths.min_inland_length") / step);

        if (last >= line.size()) {
            return false;
        }

        for (int index = coastIndex + 1; index <= last; index++) {
            Vec2 point = line.get(index);

            if (sampler.continents(point.x(), point.z()) <= coast) {
                return false;
            }
        }

        return true;
    }

    /**
     * Move the mouth to where the river's banks really end, using exact ground heights.
     *
     * Near the coast crossing, both banks are checked (a little beyond half the river width
     * to each side). On each side, the bank's end is the most seaward point from which the
     * bank stays land all the way inland. The mouth is halfway between the two bank ends.
     *
     * Args:
     *     line
     *         Center line points ordered from sea to inland.
     *     coastIndex
     *         Coast crossing from the continents value.
     *
     * Returns:
     *     The refined index of the mouth in line.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private int refineWithBanks(
            List<Vec2> line,
            int coastIndex
    ) {
        int reach = (int) Math.round(settings.num("mouths.bank_search") / settings.num("mouths.trace_step"));
        int first = Math.max(1, coastIndex - reach);
        int last = Math.min(line.size() - 2, coastIndex + reach);
        double offset = averageWidth(line, coastIndex, settings.num("mouths.trace_step")) / 2
                + settings.num("mouths.bank_offset");
        int landMinY = settings.integer("mouths.land_min_y");
        int[] bankEnd = {last, last};

        for (int side = 0; side < 2; side++) {
            double sign = side == 0 ? 1 : -1;

            for (int index = last; index >= first; index--) {
                Vec2 along = line.get(index + 1).sub(line.get(index - 1)).normalized();
                Vec2 bank = line.get(index).add(along.perpendicular().scale(sign * offset));
                boolean land = sampler.groundHeight((int) Math.floor(bank.x()), (int) Math.floor(bank.z())) >= landMinY;

                if (!land) {
                    break;
                }

                bankEnd[side] = index;
            }
        }

        return (bankEnd[0] + bankEnd[1]) / 2;
    }

    /**
     * The direction from the coast out to the sea (continents value falling).
     *
     * Args:
     *     point
     *         A point on the coast.
     *
     * Returns:
     *     Unit vector toward open sea.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private Vec2 seaDirection(
            Vec2 point
    ) {
        double reach = settings.num("mouths.direction_distance") / 4;
        double east = sampler.continents(point.x() + reach, point.z());
        double west = sampler.continents(point.x() - reach, point.z());
        double south = sampler.continents(point.x(), point.z() + reach);
        double north = sampler.continents(point.x(), point.z() - reach);

        return new Vec2(west - east, north - south).normalized();
    }

    /**
     * Average river width a short way upstream of the mouth.
     *
     * Args:
     *     line
     *         Center line points ordered from sea to inland.
     *     coastIndex
     *         Index of the mouth in line.
     *     step
     *         Spacing between line points in blocks.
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
    private double averageWidth(
            List<Vec2> line,
            int coastIndex,
            double step
    ) {
        double halfWidth = settings.num("mouths.river_half_width_noise");
        int first = coastIndex + (int) Math.round(settings.num("mouths.width_sample_start") / step);
        int last = coastIndex + (int) Math.round(settings.num("mouths.width_sample_end") / step);
        double sum = 0;
        int count = 0;

        for (int index = first; index <= Math.min(last, line.size() - 1); index++) {
            double gradient = riverGradient(line.get(index)).length();

            if (gradient > 1e-9) {
                sum += 2 * halfWidth / gradient;
                count++;
            }
        }

        return count == 0 ? 0 : sum / count;
    }

    /**
     * Rivers noise gradient per block (central differences).
     *
     * Args:
     *     point
     *         Where to measure.
     *
     * Returns:
     *     The gradient vector.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private Vec2 riverGradient(
            Vec2 point
    ) {
        double x = point.x();
        double z = point.z();
        double dx = (sampler.river(x + 1, z) - sampler.river(x - 1, z)) / 2;
        double dz = (sampler.river(x, z + 1) - sampler.river(x, z - 1)) / 2;

        return new Vec2(dx, dz);
    }

    /**
     * Whether a mouth repeats one already found.
     *
     * Args:
     *     mouth
     *         New mouth.
     *     found
     *         Mouths found so far.
     *
     * Returns:
     *     True if an existing mouth is within mouths.cluster_radius.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private boolean isRepeat(
            RiverMouth mouth,
            List<RiverMouth> found
    ) {
        double radius = settings.num("mouths.cluster_radius");

        for (RiverMouth other : found) {
            if (other.position().distance(mouth.position()) <= radius) {
                return true;
            }
        }

        return false;
    }
}

package net.lithodeltas.mod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ForkJoinPool;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

import net.lithodeltas.world.RiverMouth;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;

/**
 * Finds deltas far away without generating chunks: scans the world's terrain noise for river
 * mouths region by region (the same scan world generation uses, so results are cached and
 * shared), in rings around a point, on several threads.
 */
public final class DeltaLocator {

    /**
     * A delta found by a search.
     *
     * Args:
     *     mouth
     *         The river mouth the delta sits on.
     *     biome
     *         The land biome the delta inherits.
     *     distance
     *         Horizontal distance from the search origin in blocks.
     */
    public record Found(
            RiverMouth mouth,
            Holder<Biome> biome,
            double distance
    ) {
    }

    /**
     * How far a search has got.
     *
     * Args:
     *     searchedDistance
     *         Every delta closer than this (blocks) has been checked.
     *     maxDistance
     *         The search limit (blocks).
     *     regions
     *         Regions checked so far.
     */
    public record Progress(
            int searchedDistance,
            int maxDistance,
            int regions
    ) {
    }

    private final DeltaWorld world;
    private final BiomeSource source;
    private final Climate.Sampler climate;
    private final int threads;

    /**
     * Make a locator for one world.
     *
     * Args:
     *     world
     *         The delta world.
     *     source
     *         The world's biome source.
     *     climate
     *         The world's climate sampler.
     *     threads
     *         Worker threads (0 = all cores but two).
     *
     * Returns:
     *     The locator.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public DeltaLocator(
            DeltaWorld world,
            BiomeSource source,
            Climate.Sampler climate,
            int threads
    ) {
        this.world = world;
        world.useBiomeSource(source, climate);
        this.source = source;
        this.climate = climate;
        this.threads = threads > 0 ? threads : Math.max(1, Runtime.getRuntime().availableProcessors() - 2);
    }

    /**
     * The nearest delta whose inherited biome matches.
     *
     * Args:
     *     originX
     *         Search center x.
     *     originZ
     *         Search center z.
     *     wanted
     *         Which inherited biomes count (null = any).
     *     maxDistance
     *         Search limit in blocks.
     *     progress
     *         Called now and then with how far the search has got.
     *     cancelled
     *         Asked between rings; true stops the search.
     *
     * Returns:
     *     The nearest matching delta, or null if none is within the limit.
     *
     * Side effects:
     *     Scans and caches regions; plans the found delta to make sure it is real.
     *
     * Raises:
     *     None
     */
    public Found nearest(
            int originX,
            int originZ,
            Predicate<Holder<Biome>> wanted,
            int maxDistance,
            Consumer<Progress> progress,
            BooleanSupplier cancelled
    ) {
        int size = world.settings().world().integer("world.region_size");
        int centerX = Math.floorDiv(originX, size);
        int centerZ = Math.floorDiv(originZ, size);
        List<Found> matches = new ArrayList<>();
        int regions = 0;
        ForkJoinPool pool = new ForkJoinPool(threads);

        try {
            for (int ring = 0; (ring - 1) * size <= maxDistance; ring++) {
                if (cancelled.getAsBoolean()) {
                    return null;
                }

                List<long[]> ringRegions = ring(centerX, centerZ, ring);
                ConcurrentLinkedQueue<Found> found = new ConcurrentLinkedQueue<>();

                run(pool, ringRegions, region -> {
                    for (RiverMouth mouth : world.mouthsIn((int) region[0], (int) region[1])) {
                        double distance = Math.hypot(mouth.position().x() - originX, mouth.position().z() - originZ);

                        if (distance > maxDistance) {
                            continue;
                        }

                        Holder<Biome> biome = world.deltaBiome(mouth, source, climate);

                        if (!world.allowsDelta(mouth, source, climate)) {
                            continue;
                        }

                        if (wanted == null || wanted.test(biome)) {
                            found.add(new Found(mouth, biome, distance));
                        }
                    }
                });

                regions += ringRegions.size();
                matches.addAll(found);
                matches.sort(Comparator.comparingDouble(Found::distance));

                // Every region in later rings lies at least ring * size blocks away.
                int checked = Math.min(maxDistance, ring * size);
                Found best = firstReal(matches, checked);

                if (best != null) {
                    return best;
                }

                progress.accept(new Progress(checked, maxDistance, regions));
            }

            return firstReal(matches, maxDistance);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Every delta in a square around a point (for building test lists).
     *
     * Args:
     *     originX
     *         Center x.
     *     originZ
     *         Center z.
     *     distance
     *         Half the square's side in blocks.
     *     progress
     *         Called after each ring.
     *     cancelled
     *         Asked between rings; true stops the survey.
     *
     * Returns:
     *     The mouths found with their inherited biomes, nearest first (not planned, so a few
     *     may fail planning and have no delta in game).
     *
     * Side effects:
     *     Scans and caches regions.
     *
     * Raises:
     *     None
     */
    public List<Found> survey(
            int originX,
            int originZ,
            int distance,
            Consumer<Progress> progress,
            BooleanSupplier cancelled
    ) {
        int size = world.settings().world().integer("world.region_size");
        int centerX = Math.floorDiv(originX, size);
        int centerZ = Math.floorDiv(originZ, size);
        int rings = Math.floorDiv(distance, size) + 1;
        ConcurrentLinkedQueue<Found> found = new ConcurrentLinkedQueue<>();
        int regions = 0;
        ForkJoinPool pool = new ForkJoinPool(threads);

        try {
            for (int ring = 0; ring <= rings && !cancelled.getAsBoolean(); ring++) {
                List<long[]> ringRegions = ring(centerX, centerZ, ring);

                run(pool, ringRegions, region -> {
                    for (RiverMouth mouth : world.mouthsIn((int) region[0], (int) region[1])) {
                        boolean inside = Math.abs(mouth.position().x() - originX) <= distance
                                && Math.abs(mouth.position().z() - originZ) <= distance;

                        if (inside && world.allowsDelta(mouth, source, climate)) {
                            double away = Math.hypot(mouth.position().x() - originX, mouth.position().z() - originZ);

                            found.add(new Found(mouth, world.deltaBiome(mouth, source, climate), away));
                        }
                    }
                });

                regions += ringRegions.size();
                progress.accept(new Progress(Math.min(distance, ring * size), distance, regions));
            }
        } finally {
            pool.shutdownNow();
        }

        List<Found> sorted = new ArrayList<>(found);

        sorted.sort(Comparator.comparingDouble(Found::distance));

        return sorted;
    }

    /**
     * The nearest match within a distance whose delta really plans (drops failed ones).
     *
     * Args:
     *     matches
     *         Matches sorted nearest first (failed ones are removed from it).
     *     within
     *         Only matches at most this far count.
     *
     * Returns:
     *     The match, or null.
     *
     * Side effects:
     *     Plans deltas; removes failed matches from the list.
     *
     * Raises:
     *     None
     */
    private Found firstReal(
            List<Found> matches,
            double within
    ) {
        while (!matches.isEmpty() && matches.get(0).distance() <= within) {
            Found candidate = matches.get(0);

            if (world.hasDelta(candidate.mouth())) {
                return candidate;
            }

            matches.remove(0);
        }

        return null;
    }

    /**
     * The regions on one square ring around a center region.
     *
     * Args:
     *     centerX
     *         Center region x.
     *     centerZ
     *         Center region z.
     *     ring
     *         Ring number (0 = the center region).
     *
     * Returns:
     *     Region coordinates as {x, z}.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static List<long[]> ring(
            int centerX,
            int centerZ,
            int ring
    ) {
        List<long[]> regions = new ArrayList<>();

        if (ring == 0) {
            regions.add(new long[] {centerX, centerZ});

            return regions;
        }

        for (int offset = -ring; offset <= ring; offset++) {
            regions.add(new long[] {centerX + offset, centerZ - ring});
            regions.add(new long[] {centerX + offset, centerZ + ring});
        }

        for (int offset = -ring + 1; offset <= ring - 1; offset++) {
            regions.add(new long[] {centerX - ring, centerZ + offset});
            regions.add(new long[] {centerX + ring, centerZ + offset});
        }

        return regions;
    }

    /**
     * Run a task for every region on the pool and wait for all of them.
     *
     * Args:
     *     pool
     *         The worker pool.
     *     regions
     *         The regions.
     *     task
     *         The work per region.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Whatever the task does.
     *
     * Raises:
     *     IllegalStateException
     *         If a task failed or the wait was interrupted.
     */
    private static void run(
            ForkJoinPool pool,
            List<long[]> regions,
            Consumer<long[]> task
    ) {
        try {
            pool.submit(() -> regions.parallelStream().forEach(task)).get();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();

            throw new IllegalStateException("delta search interrupted", failure);
        } catch (ExecutionException failure) {
            throw new IllegalStateException("delta search failed", failure.getCause());
        }
    }
}

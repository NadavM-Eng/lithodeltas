package net.lithodeltas.world;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

/**
 * A square of a world's terrain, recorded once with the world's own TerrainSampler, that
 * answers the same three questions afterwards (rivers noise, continents noise, ground height)
 * without the world. The settings screen's preview places a recorded delta on it with the
 * game's own DeltaPlacement. Values between samples are interpolated; outside the square the
 * nearest edge value is used.
 */
public final class RecordedTerrain implements TerrainSampler {

    private final int minX;
    private final int minZ;
    private final int step;
    private final int samples;
    private final float[] river;
    private final float[] continents;
    private final short[] ground;

    /**
     * Wrap recorded samples.
     *
     * Args:
     *     minX
     *         Block x of the first sample.
     *     minZ
     *         Block z of the first sample.
     *     step
     *         Blocks between samples.
     *     samples
     *         Samples per side.
     *     river
     *         Rivers noise, row by row.
     *     continents
     *         Continents noise, row by row.
     *     ground
     *         Ground height, row by row.
     *
     * Returns:
     *     The recording.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When an array has the wrong length.
     */
    public RecordedTerrain(
            int minX,
            int minZ,
            int step,
            int samples,
            float[] river,
            float[] continents,
            short[] ground
    ) {
        int count = samples * samples;

        if (river.length != count || continents.length != count || ground.length != count) {
            throw new IllegalArgumentException("recorded terrain arrays must hold " + count + " samples");
        }

        this.minX = minX;
        this.minZ = minZ;
        this.step = step;
        this.samples = samples;
        this.river = river;
        this.continents = continents;
        this.ground = ground;
    }

    /**
     * Record a square around a centre with a world's sampler, on several threads.
     *
     * Args:
     *     real
     *         The world's sampler.
     *     centreX
     *         Block x of the centre.
     *     centreZ
     *         Block z of the centre.
     *     halfSize
     *         Blocks from the centre to each edge.
     *     step
     *         Blocks between samples.
     *     threads
     *         Worker threads.
     *     rowsDone
     *         Told the number of finished rows from time to time.
     *
     * Returns:
     *     The recording.
     *
     * Side effects:
     *     Runs worker threads until done.
     *
     * Raises:
     *     IllegalStateException
     *         When a worker fails.
     */
    public static RecordedTerrain record(
            TerrainSampler real,
            int centreX,
            int centreZ,
            int halfSize,
            int step,
            int threads,
            IntConsumer rowsDone
    ) {
        int samples = 2 * halfSize / step + 1;
        int minX = centreX - halfSize;
        int minZ = centreZ - halfSize;
        float[] river = new float[samples * samples];
        float[] continents = new float[samples * samples];
        short[] ground = new short[samples * samples];
        AtomicInteger done = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, threads));
        List<Future<?>> jobs = new ArrayList<>();

        for (int row = 0; row < samples; row++) {
            int z = minZ + row * step;
            int rowStart = row * samples;

            jobs.add(pool.submit(() -> {
                for (int column = 0; column < samples; column++) {
                    int x = minX + column * step;
                    river[rowStart + column] = (float) real.river(x, z);
                    continents[rowStart + column] = (float) real.continents(x, z);
                    ground[rowStart + column] = (short) real.groundHeight(x, z);
                }

                rowsDone.accept(done.incrementAndGet());
            }));
        }

        try {
            for (Future<?> job : jobs) {
                job.get();
            }
        } catch (Exception failure) {
            throw new IllegalStateException("terrain recording failed", failure);
        } finally {
            pool.shutdownNow();
        }

        return new RecordedTerrain(minX, minZ, step, samples, river, continents, ground);
    }

    @Override
    public double river(
            double x,
            double z
    ) {
        return interpolate(river, x, z);
    }

    @Override
    public double continents(
            double x,
            double z
    ) {
        return interpolate(continents, x, z);
    }

    @Override
    public int groundHeight(
            int x,
            int z
    ) {
        double gx = (x - minX) / (double) step;
        double gz = (z - minZ) / (double) step;
        int column = clamp((int) Math.floor(gx));
        int row = clamp((int) Math.floor(gz));
        int nextColumn = clamp(column + 1);
        int nextRow = clamp(row + 1);
        double fx = Math.max(0, Math.min(1, gx - column));
        double fz = Math.max(0, Math.min(1, gz - row));
        double top = ground[row * samples + column] * (1 - fx) + ground[row * samples + nextColumn] * fx;
        double bottom = ground[nextRow * samples + column] * (1 - fx) + ground[nextRow * samples + nextColumn] * fx;

        return (int) Math.round(top * (1 - fz) + bottom * fz);
    }

    /**
     * Bilinear value of a recorded field at a block position.
     *
     * Args:
     *     field
     *         The samples.
     *     x
     *         Block x.
     *     z
     *         Block z.
     *
     * Returns:
     *     The interpolated value.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private double interpolate(
            float[] field,
            double x,
            double z
    ) {
        double gx = (x - minX) / step;
        double gz = (z - minZ) / step;
        int column = clamp((int) Math.floor(gx));
        int row = clamp((int) Math.floor(gz));
        int nextColumn = clamp(column + 1);
        int nextRow = clamp(row + 1);
        double fx = Math.max(0, Math.min(1, gx - column));
        double fz = Math.max(0, Math.min(1, gz - row));
        double top = field[row * samples + column] * (1 - fx) + field[row * samples + nextColumn] * fx;
        double bottom = field[nextRow * samples + column] * (1 - fx) + field[nextRow * samples + nextColumn] * fx;

        return top * (1 - fz) + bottom * fz;
    }

    /**
     * Keep a sample index inside the square.
     *
     * Args:
     *     index
     *         Row or column index.
     *
     * Returns:
     *     The index, within 0..samples-1.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private int clamp(
            int index
    ) {
        return Math.max(0, Math.min(samples - 1, index));
    }

    /**
     * Block x of the square's west edge.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Block x.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public int minX() {
        return minX;
    }

    /**
     * Block z of the square's north edge.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Block z.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public int minZ() {
        return minZ;
    }

    /**
     * Side of the square in blocks.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Blocks.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public int span() {
        return (samples - 1) * step;
    }

    /**
     * Write the recording.
     *
     * Args:
     *     out
     *         Target stream.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes to the stream.
     *
     * Raises:
     *     IOException
     *         When writing fails.
     */
    void write(
            DataOutputStream out
    ) throws IOException {
        out.writeInt(minX);
        out.writeInt(minZ);
        out.writeInt(step);
        out.writeInt(samples);

        for (int i = 0; i < river.length; i++) {
            out.writeFloat(river[i]);
            out.writeFloat(continents[i]);
            out.writeShort(ground[i]);
        }
    }

    /**
     * Read a recording written by write().
     *
     * Args:
     *     in
     *         Source stream.
     *
     * Returns:
     *     The recording.
     *
     * Side effects:
     *     Reads from the stream.
     *
     * Raises:
     *     IOException
     *         When reading fails.
     */
    static RecordedTerrain read(
            DataInputStream in
    ) throws IOException {
        int minX = in.readInt();
        int minZ = in.readInt();
        int step = in.readInt();
        int samples = in.readInt();
        float[] river = new float[samples * samples];
        float[] continents = new float[samples * samples];
        short[] ground = new short[samples * samples];

        for (int i = 0; i < river.length; i++) {
            river[i] = in.readFloat();
            continents[i] = in.readFloat();
            ground[i] = in.readShort();
        }

        return new RecordedTerrain(minX, minZ, step, samples, river, continents, ground);
    }
}

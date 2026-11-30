package net.lithodeltas.world;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import net.lithodeltas.delta.Vec2;

/**
 * One recorded real delta for the settings screen's preview (/lithodeltas capture): the world
 * seed, the river mouth exactly as the game found it, and the terrain around it. With these the
 * preview runs the game's own planner and placement and gets the delta the world would make
 * there with the settings on the screen. Saved as a small gzip file.
 *
 * Args:
 *     worldSeed
 *         The world's seed (gives the delta's planner seed at this mouth).
 *     mouth
 *         The river mouth (position, directions, width, centre line, coast).
 *     terrain
 *         The recorded terrain around the mouth.
 *     label
 *         Plain description shown on the screen (where and when it was recorded).
 *     riverMultiplier
 *         rivers.size_multiplier when it was recorded (the preview scales the river's width
 *         by the current value divided by this one).
 */
public record PreviewScene(
        long worldSeed,
        RiverMouth mouth,
        RecordedTerrain terrain,
        String label,
        double riverMultiplier
) {

    private static final int MAGIC = 0x4C444353;
    private static final int VERSION = 1;

    /**
     * Save the scene.
     *
     * Args:
     *     file
     *         Target file.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes the file (replacing it).
     *
     * Raises:
     *     IOException
     *         When writing fails.
     */
    public void save(
            Path file
    ) throws IOException {
        Files.createDirectories(file.getParent());

        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(file))))) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeLong(worldSeed);
            out.writeUTF(label);
            out.writeDouble(riverMultiplier);
            writeMouth(out, mouth);
            terrain.write(out);
        }
    }

    /**
     * Load a saved scene.
     *
     * Args:
     *     file
     *         The file.
     *
     * Returns:
     *     The scene.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IOException
     *         When the file is missing, unreadable or not a scene of this version.
     */
    public static PreviewScene load(
            Path file
    ) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))) {
            if (in.readInt() != MAGIC || in.readInt() != VERSION) {
                throw new IOException(file + " is not a delta preview recording of this version");
            }

            long seed = in.readLong();
            String label = in.readUTF();
            double multiplier = in.readDouble();
            RiverMouth mouth = readMouth(in);
            RecordedTerrain terrain = RecordedTerrain.read(in);

            return new PreviewScene(seed, mouth, terrain, label, multiplier);
        }
    }

    /**
     * Write a river mouth.
     *
     * Args:
     *     out
     *         Target stream.
     *     mouth
     *         The mouth.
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
    private static void writeMouth(
            DataOutputStream out,
            RiverMouth mouth
    ) throws IOException {
        writeVec(out, mouth.position());
        writeVec(out, mouth.riverDirection());
        writeVec(out, mouth.seaDirection());
        out.writeDouble(mouth.width());
        writeVec(out, mouth.coast());
        out.writeInt(mouth.centerLine().size());

        for (Vec2 point : mouth.centerLine()) {
            writeVec(out, point);
        }
    }

    /**
     * Read a river mouth written by writeMouth().
     *
     * Args:
     *     in
     *         Source stream.
     *
     * Returns:
     *     The mouth.
     *
     * Side effects:
     *     Reads from the stream.
     *
     * Raises:
     *     IOException
     *         When reading fails.
     */
    private static RiverMouth readMouth(
            DataInputStream in
    ) throws IOException {
        Vec2 position = readVec(in);
        Vec2 riverDirection = readVec(in);
        Vec2 seaDirection = readVec(in);
        double width = in.readDouble();
        Vec2 coast = readVec(in);
        int count = in.readInt();
        List<Vec2> centerLine = new ArrayList<>(count);

        for (int i = 0; i < count; i++) {
            centerLine.add(readVec(in));
        }

        return new RiverMouth(position, riverDirection, seaDirection, width, centerLine, coast);
    }

    /**
     * Write a point.
     *
     * Args:
     *     out
     *         Target stream.
     *     point
     *         The point.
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
    private static void writeVec(
            DataOutputStream out,
            Vec2 point
    ) throws IOException {
        out.writeDouble(point.x());
        out.writeDouble(point.z());
    }

    /**
     * Read a point.
     *
     * Args:
     *     in
     *         Source stream.
     *
     * Returns:
     *     The point.
     *
     * Side effects:
     *     Reads from the stream.
     *
     * Raises:
     *     IOException
     *         When reading fails.
     */
    private static Vec2 readVec(
            DataInputStream in
    ) throws IOException {
        return new Vec2(in.readDouble(), in.readDouble());
    }
}

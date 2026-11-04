package net.lithodeltas.mod;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.CRC32;

import net.lithodeltas.delta.DeltaSettings;
import net.lithodeltas.delta.Vec2;
import net.lithodeltas.world.MouthFinder;
import net.lithodeltas.world.RiverMouth;

/**
 * Remembers which river mouths each region has, on disk, so a region is scanned only once
 * per seed and settings (searches and surveys repeat instantly, also after a restart).
 *
 * The file name holds the seed and a fingerprint of everything that decides where mouths are
 * (the mouth, river and world settings and the mouth finder's code), so changing any of them
 * starts a new file instead of reusing stale mouths.
 *
 * File format, one region per line:
 *     regionX regionZ count [x z riverDx riverDz seaDx seaDz coastX coastZ width points px pz ...] ...
 */
public final class MouthCache {

    private final Path file;
    private final Map<Long, List<RiverMouth>> stored = new ConcurrentHashMap<>();

    /**
     * Open (or start) the cache for one seed and settings.
     *
     * Args:
     *     folder
     *         Cache folder.
     *     seed
     *         World seed.
     *     settings
     *         World settings (mouths.*, rivers.* and world.* keys are fingerprinted).
     *
     * Returns:
     *     The cache (empty if the file is missing or unreadable).
     *
     * Side effects:
     *     Reads the cache file.
     *
     * Raises:
     *     None
     */
    public MouthCache(
            Path folder,
            long seed,
            DeltaSettings settings
    ) {
        this.file = folder.resolve(String.format(Locale.ROOT, "mouths2_%d_%08x.txt", seed, fingerprint(settings)));

        if (!Files.exists(file)) {
            return;
        }

        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                read(line);
            }
        } catch (IOException | RuntimeException failure) {
            System.err.println("[lithodeltas] ignoring unreadable mouth cache " + file + ": " + failure);
            stored.clear();
        }
    }

    /**
     * The cached mouths of a region, handed over once (the caller keeps them, so the cache
     * does not hold a second copy).
     *
     * Args:
     *     key
     *         Region key (x << 32 ^ z).
     *
     * Returns:
     *     The mouths, or null if the region was never scanned.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public List<RiverMouth> get(
            long key
    ) {
        return stored.remove(key);
    }

    /**
     * Remember a scanned region (appended to the file).
     *
     * Args:
     *     regionX
     *         Region x.
     *     regionZ
     *         Region z.
     *     mouths
     *         Its mouths.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Appends a line to the cache file; write failures are logged and ignored.
     *
     * Raises:
     *     None
     */
    public synchronized void put(
            int regionX,
            int regionZ,
            List<RiverMouth> mouths
    ) {
        StringBuilder line = new StringBuilder();

        line.append(regionX).append(' ').append(regionZ).append(' ').append(mouths.size());

        for (RiverMouth mouth : mouths) {
            append(line, mouth.position());
            append(line, mouth.riverDirection());
            append(line, mouth.seaDirection());
            append(line, mouth.coast());
            line.append(' ').append(mouth.width()).append(' ').append(mouth.centerLine().size());

            for (Vec2 point : mouth.centerLine()) {
                append(line, point);
            }
        }

        try {
            Files.createDirectories(file.getParent());

            try (BufferedWriter out = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                out.write(line.toString());
                out.newLine();
            }
        } catch (IOException failure) {
            System.err.println("[lithodeltas] cannot write mouth cache " + file + ": " + failure);
        }
    }

    /**
     * Parse one cache line into the map.
     *
     * Args:
     *     line
     *         The line.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Adds to the map.
     *
     * Raises:
     *     RuntimeException
     *         If the line is malformed.
     */
    private void read(
            String line
    ) {
        if (line.isBlank()) {
            return;
        }

        String[] parts = line.trim().split(" ");
        int at = 0;
        int regionX = Integer.parseInt(parts[at++]);
        int regionZ = Integer.parseInt(parts[at++]);
        int count = Integer.parseInt(parts[at++]);
        List<RiverMouth> mouths = new ArrayList<>();

        for (int index = 0; index < count; index++) {
            Vec2 position = new Vec2(Double.parseDouble(parts[at++]), Double.parseDouble(parts[at++]));
            Vec2 river = new Vec2(Double.parseDouble(parts[at++]), Double.parseDouble(parts[at++]));
            Vec2 sea = new Vec2(Double.parseDouble(parts[at++]), Double.parseDouble(parts[at++]));
            Vec2 coast = new Vec2(Double.parseDouble(parts[at++]), Double.parseDouble(parts[at++]));
            double width = Double.parseDouble(parts[at++]);
            int points = Integer.parseInt(parts[at++]);
            List<Vec2> centerLine = new ArrayList<>();

            for (int point = 0; point < points; point++) {
                centerLine.add(new Vec2(Double.parseDouble(parts[at++]), Double.parseDouble(parts[at++])));
            }

            mouths.add(new RiverMouth(position, river, sea, width, List.copyOf(centerLine), coast));
        }

        stored.put(((long) regionX << 32) ^ (regionZ & 0xffffffffL), List.copyOf(mouths));
    }

    /**
     * Add a point to a line.
     *
     * Args:
     *     line
     *         The line.
     *     point
     *         The point.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Appends to the line.
     *
     * Raises:
     *     None
     */
    private static void append(
            StringBuilder line,
            Vec2 point
    ) {
        line.append(' ').append(point.x()).append(' ').append(point.z());
    }

    /**
     * A checksum of everything that decides where mouths are.
     *
     * Args:
     *     settings
     *         World settings.
     *
     * Returns:
     *     The checksum.
     *
     * Side effects:
     *     Reads the mouth finder's class file from the mod jar.
     *
     * Raises:
     *     None
     */
    private static long fingerprint(
            DeltaSettings settings
    ) {
        CRC32 crc = new CRC32();
        Map<String, String> sorted = new TreeMap<>(settings.asMap());

        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            String key = entry.getKey();
            boolean matters = key.startsWith("mouths.") || key.startsWith("rivers.") || key.startsWith("world.");

            if (matters && !key.equals("world.debug_log")) {
                crc.update((key + "=" + entry.getValue() + "\n").getBytes(StandardCharsets.UTF_8));
            }
        }

        for (String name : new String[] {"/net/lithodeltas/world/MouthFinder.class", "/net/lithodeltas/mod/DeltaWorld$RealTerrain.class"}) {
            try (InputStream in = MouthFinder.class.getResourceAsStream(name)) {
                if (in != null) {
                    crc.update(in.readAllBytes());
                }
            } catch (IOException ignored) {
                crc.update(name.getBytes(StandardCharsets.UTF_8));
            }
        }

        return crc.getValue();
    }
}

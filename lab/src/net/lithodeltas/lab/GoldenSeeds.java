package net.lithodeltas.lab;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Stores seeds the user marks in the lab: golden (a reference to keep) or rejected (with why).
 *
 * Two files in the golden-seeds folder, both append-only:
 *     golden-seeds.jsonl
 *         One JSON object per mark: seed, verdict, note, slider overrides, date. Read by the lab.
 *     GOLDEN_SEEDS.md
 *         The same marks as a readable table, for the user and for any AI picking up the project.
 */
public final class GoldenSeeds {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final Path folder;
    private final ZoneId zone;

    /**
     * Create a store.
     *
     * Args:
     *     folder
     *         The golden-seeds folder (created when missing).
     *     zone
     *         Time zone for the date column.
     *
     * Returns:
     *     A new store.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public GoldenSeeds(
            Path folder,
            ZoneId zone
    ) {
        this.folder = folder;
        this.zone = zone;
    }

    /**
     * Record one mark.
     *
     * Args:
     *     seed
     *         The delta seed.
     *     verdict
     *         "golden" or "rejected".
     *     note
     *         The user's comment.
     *     overrides
     *         Slider values that differ from the config file.
     *     configVersion
     *         The config's lab.config_version, so the mark can be reproduced later.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Appends to both files (creates them with headers when missing).
     *
     * Raises:
     *     IOException
     *         When the files cannot be written.
     */
    public synchronized void add(
            long seed,
            String verdict,
            String note,
            Map<String, String> overrides,
            String configVersion
    ) throws IOException {
        Files.createDirectories(folder);

        String date = ZonedDateTime.now(zone).format(STAMP);

        Json line = new Json().raw("{");
        line.key("seed").value(seed).raw(",");
        line.key("verdict").value(verdict).raw(",");
        line.key("note").value(note).raw(",");
        line.key("date").value(date).raw(",");
        line.key("config_version").value(configVersion).raw(",");
        line.key("overrides").value(overrides).raw("}");

        Path jsonl = folder.resolve("golden-seeds.jsonl");
        Files.writeString(jsonl, line + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);

        Path markdown = folder.resolve("GOLDEN_SEEDS.md");

        if (!Files.exists(markdown)) {
            String header = "# Golden seeds\n\n"
                    + "Seeds marked in Delta Lab. Golden = reference to keep; rejected = what is wrong.\n"
                    + "Slider overrides are relative to `mod/config/delta-lab.properties` of the listed config version.\n\n"
                    + "| Date | Seed | Verdict | Note | Config | Overrides |\n"
                    + "| --- | --- | --- | --- | --- | --- |\n";

            Files.writeString(markdown, header, StandardCharsets.UTF_8);
        }

        String row = "| " + date
                + " | " + seed
                + " | " + verdict
                + " | " + cell(note)
                + " | " + configVersion
                + " | " + cell(overrides.isEmpty() ? "defaults" : overrides.toString())
                + " |\n";

        Files.writeString(markdown, row, StandardCharsets.UTF_8, StandardOpenOption.APPEND);
    }

    /**
     * All recorded marks as JSON lines.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The stored JSON objects, oldest first (empty when nothing is stored).
     *
     * Side effects:
     *     Reads the file.
     *
     * Raises:
     *     IOException
     *         When the file exists but cannot be read.
     */
    public synchronized List<String> all() throws IOException {
        Path jsonl = folder.resolve("golden-seeds.jsonl");
        List<String> lines = new ArrayList<>();

        if (!Files.exists(jsonl)) {
            return lines;
        }

        for (String line : Files.readAllLines(jsonl, StandardCharsets.UTF_8)) {
            if (!line.isBlank()) {
                lines.add(line.trim());
            }
        }

        return lines;
    }

    /**
     * Make text safe for one markdown table cell.
     *
     * Args:
     *     text
     *         Raw text.
     *
     * Returns:
     *     Text without line breaks or pipe characters.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static String cell(
            String text
    ) {
        return text.replace("|", "/").replace("\r", " ").replace("\n", " ");
    }
}

package net.lithodeltas.lab;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.awt.Desktop;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;

import net.lithodeltas.delta.DeltaGenerator;
import net.lithodeltas.delta.DeltaSettings;

/**
 * Delta Lab: a small local web server that runs the Java delta generator and serves the
 * browser viewer. Nothing here touches Minecraft.
 *
 * Endpoints:
 *     GET  /                      The viewer page.
 *     GET  /api/config            Slider definitions and current config values.
 *     GET  /api/generate?seed=..  One generated delta (any config key can be overridden).
 *     GET  /api/golden            Marked seeds.
 *     POST /api/golden            Mark a seed golden/rejected (form fields: seed, verdict, note, overrides).
 *     GET  /api/presets           Names of saved presets.
 *     GET  /api/preset?name=..    One preset's slider values.
 *     POST /api/preset            Save a preset (form fields: name, values as a query string).
 *     GET  /files/approved/<name> An approved concept image, for side-by-side comparison.
 *     GET  /api/worlds            Worlds in the configured Minecraft saves folder.
 *     POST /api/export            Export a delta as a data pack (form: seed, overrides,
 *                                 direction, world). See MinecraftExporter.
 */
public final class DeltaLab {

    private static final int CACHE_SIZE = 96;

    private final Path projectRoot;
    private final Path configFile;
    private final Path exportConfigFile;
    private final GoldenSeeds golden;
    private final ZoneId zone = ZoneId.of("Asia/Jerusalem");

    private final Map<String, byte[]> cache = new LinkedHashMap<>(CACHE_SIZE, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(
                Map.Entry<String, byte[]> eldest
        ) {
            return size() > CACHE_SIZE;
        }
    };

    /**
     * Create the lab.
     *
     * Args:
     *     projectRoot
     *         The addon project folder (contains mod/, golden-seeds/, approved-concepts/).
     *
     * Returns:
     *     A new lab.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public DeltaLab(
            Path projectRoot
    ) {
        this.projectRoot = projectRoot;
        this.configFile = projectRoot.resolve("mod").resolve("config").resolve("delta-lab.properties");
        this.exportConfigFile = projectRoot.resolve("mod").resolve("config").resolve("minecraft-export.properties");
        this.golden = new GoldenSeeds(projectRoot.resolve("golden-seeds"), zone);
    }

    /**
     * Start the lab from the command line.
     *
     * Args:
     *     args
     *         Optional: --root <project folder> --port <number> --no-browser
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Starts a web server on localhost and opens the browser.
     *
     * Raises:
     *     Exception
     *         When the server cannot start.
     */
    public static void main(
            String[] args
    ) throws Exception {
        Path root = Path.of("..").toAbsolutePath().normalize();
        int port = 8765;
        boolean openBrowser = true;

        for (int index = 0; index < args.length; index++) {
            switch (args[index]) {
                case "--root" -> root = Path.of(args[++index]).toAbsolutePath().normalize();
                case "--port" -> port = Integer.parseInt(args[++index]);
                case "--no-browser" -> openBrowser = false;
                default -> System.out.println("Ignoring unknown argument: " + args[index]);
            }
        }

        new DeltaLab(root).start(port, openBrowser);
    }

    /**
     * Start the server (trying the next ports when one is busy) and open the browser.
     *
     * Args:
     *     port
     *         First port to try.
     *     openBrowser
     *         Whether to open the default browser.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Starts the server threads; prints the address.
     *
     * Raises:
     *     IOException
     *         When no port could be bound or the config is unreadable.
     */
    public void start(
            int port,
            boolean openBrowser
    ) throws IOException {
        DeltaSettings.load(configFile);

        HttpServer server = null;
        int chosen = port;

        for (int attempt = 0; attempt < 10 && server == null; attempt++) {
            try {
                chosen = port + attempt;
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", chosen), 0);
            } catch (BindException busy) {
                server = null;
            }
        }

        if (server == null) {
            throw new IOException("No free port from " + port + " to " + (port + 9));
        }

        int threads = Math.max(2, Runtime.getRuntime().availableProcessors());
        server.setExecutor(Executors.newFixedThreadPool(threads));
        server.createContext("/", this::handle);
        server.start();

        String address = "http://localhost:" + chosen + "/";

        System.out.println("Delta Lab running at " + address);
        System.out.println("Project folder: " + projectRoot);
        System.out.println("Close this window to stop the lab.");

        if (openBrowser) {
            openInBrowser(address);
        }
    }

    /**
     * Route one request.
     *
     * Args:
     *     exchange
     *         The HTTP exchange.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Sends a response.
     *
     * Raises:
     *     IOException
     *         When the response cannot be sent.
     */
    private void handle(
            HttpExchange exchange
    ) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String method = exchange.getRequestMethod();

        try {
            if (path.equals("/") || path.equals("/index.html")) {
                sendResource(exchange, "/web/index.html", "text/html; charset=utf-8");
            } else if (path.equals("/api/config")) {
                send(exchange, 200, "application/json", configJson().getBytes(StandardCharsets.UTF_8));
            } else if (path.equals("/api/generate")) {
                send(exchange, 200, "application/json", generate(exchange.getRequestURI().getRawQuery()));
            } else if (path.equals("/api/golden") && method.equals("POST")) {
                markSeed(exchange);
                send(exchange, 200, "application/json", "{\"ok\":true}".getBytes(StandardCharsets.UTF_8));
            } else if (path.equals("/api/golden")) {
                String body = "[" + String.join(",", golden.all()) + "]";
                send(exchange, 200, "application/json", body.getBytes(StandardCharsets.UTF_8));
            } else if (path.equals("/api/presets")) {
                send(exchange, 200, "application/json", Json.encode(presetNames()).getBytes(StandardCharsets.UTF_8));
            } else if (path.equals("/api/preset") && method.equals("POST")) {
                String saved = savePreset(exchange);
                send(exchange, 200, "application/json", new Json().raw("{").key("file").value(saved).raw("}").toString().getBytes(StandardCharsets.UTF_8));
            } else if (path.equals("/api/preset")) {
                String name = parseQuery(exchange.getRequestURI().getRawQuery()).getOrDefault("name", "");
                send(exchange, 200, "application/json", Json.encode(loadPreset(name)).getBytes(StandardCharsets.UTF_8));
            } else if (path.startsWith("/files/approved/")) {
                sendApproved(exchange, path.substring("/files/approved/".length()));
            } else if (path.equals("/api/worlds")) {
                send(exchange, 200, "application/json", Json.encode(worldNames()).getBytes(StandardCharsets.UTF_8));
            } else if (path.equals("/api/export") && method.equals("POST")) {
                send(exchange, 200, "application/json", exportDelta(exchange).getBytes(StandardCharsets.UTF_8));
            } else if (path.equals("/api/approved")) {
                send(exchange, 200, "application/json", Json.encode(approvedNames()).getBytes(StandardCharsets.UTF_8));
            } else {
                send(exchange, 404, "text/plain", "Not found".getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception error) {
            String message = Json.encode(Map.of("error", String.valueOf(error.getMessage())));
            send(exchange, 500, "application/json", message.getBytes(StandardCharsets.UTF_8));
        }
    }

    /**
     * Generate (or fetch from cache) one delta.
     *
     * Args:
     *     rawQuery
     *         URL query: seed=..., step=..., plus any config key overrides.
     *
     * Returns:
     *     JSON bytes.
     *
     * Side effects:
     *     Reads the config file; caches the result.
     *
     * Raises:
     *     IOException
     *         When the config cannot be read.
     */
    private byte[] generate(
            String rawQuery
    ) throws IOException {
        DeltaSettings base = DeltaSettings.load(configFile);
        Map<String, String> query = parseQuery(rawQuery);
        String cacheKey = base.asMap().hashCode() + "|" + new TreeMap<>(query);

        synchronized (cache) {
            byte[] cached = cache.get(cacheKey);

            if (cached != null) {
                return cached;
            }
        }

        long seed = Long.parseLong(query.getOrDefault("seed", "1"));
        int step = Integer.parseInt(query.getOrDefault("step", "2"));

        DeltaSettings settings = base.withOverrides(query);
        DeltaGenerator.Result result = new DeltaGenerator(settings).generate(seed);
        byte[] body = ResultEncoder.encode(result, step).getBytes(StandardCharsets.UTF_8);

        synchronized (cache) {
            cache.put(cacheKey, body);
        }

        return body;
    }

    /**
     * Build the slider/config description for the viewer.
     *
     * Args:
     *     None
     *
     * Returns:
     *     JSON text with "values" and "sliders".
     *
     * Side effects:
     *     Reads the config file.
     *
     * Raises:
     *     IOException
     *         When the config cannot be read.
     */
    private String configJson() throws IOException {
        Map<String, String> values = DeltaSettings.load(configFile).asMap();
        List<Map<String, Object>> sliders = new ArrayList<>();
        Map<String, String> plain = new TreeMap<>();

        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (!entry.getKey().startsWith("slider.")) {
                plain.put(entry.getKey(), entry.getValue());
            }
        }

        List<String> sliderLines = sliderOrder();

        for (String key : sliderLines) {
            String[] parts = values.get("slider." + key).split(",", 5);
            Map<String, Object> slider = new LinkedHashMap<>();

            slider.put("key", key);
            slider.put("min", Double.parseDouble(parts[0].trim()));
            slider.put("max", Double.parseDouble(parts[1].trim()));
            slider.put("step", Double.parseDouble(parts[2].trim()));
            slider.put("group", parts[3].trim());
            slider.put("label", parts[4].trim());
            slider.put("value", Double.parseDouble(plain.getOrDefault(key, "0")));

            sliders.add(slider);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("values", plain);
        result.put("sliders", sliders);

        return Json.encode(result);
    }

    /**
     * Slider keys in the order they appear in the config file.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Config keys that have a slider line.
     *
     * Side effects:
     *     Reads the config file.
     *
     * Raises:
     *     IOException
     *         When the config cannot be read.
     */
    private List<String> sliderOrder() throws IOException {
        List<String> keys = new ArrayList<>();

        for (String line : Files.readAllLines(configFile, StandardCharsets.UTF_8)) {
            String trimmed = line.trim();

            if (trimmed.startsWith("slider.") && trimmed.contains("=")) {
                String key = trimmed.substring("slider.".length(), trimmed.indexOf('=')).trim();
                keys.add(key);
            }
        }

        return keys;
    }

    /**
     * Record a golden/rejected mark from a form post.
     *
     * Args:
     *     exchange
     *         The HTTP exchange (body: seed, verdict, note, overrides as a query string).
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Appends to the golden-seeds files.
     *
     * Raises:
     *     IOException
     *         When the body cannot be read or files cannot be written.
     */
    private void markSeed(
            HttpExchange exchange
    ) throws IOException {
        Map<String, String> form = parseQuery(readBody(exchange));
        Map<String, String> overrides = parseQuery(form.getOrDefault("overrides", ""));
        String version = DeltaSettings.load(configFile).asMap().getOrDefault("lab.config_version", "?");

        golden.add(
                Long.parseLong(form.get("seed")),
                form.getOrDefault("verdict", "golden"),
                form.getOrDefault("note", ""),
                overrides,
                version
        );
    }

    /**
     * Folder that holds presets.
     *
     * Args:
     *     None
     *
     * Returns:
     *     mod/config/presets
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private Path presetFolder() {
        return configFile.getParent().resolve("presets");
    }

    /**
     * Make a preset name safe for a file name.
     *
     * Args:
     *     name
     *         Name typed by the user.
     *
     * Returns:
     *     The name with only letters, digits, '-' and '_'.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When nothing usable is left.
     */
    private static String safeName(
            String name
    ) {
        String safe = name.trim().replaceAll("[^A-Za-z0-9_-]", "_");

        if (safe.isEmpty()) {
            throw new IllegalArgumentException("Preset name is empty");
        }

        return safe;
    }

    /**
     * Save the given slider values as a named preset (overwrites a preset of the same name).
     *
     * Args:
     *     exchange
     *         The HTTP exchange (body: name, values as a query string).
     *
     * Returns:
     *     The preset file's path relative to the project.
     *
     * Side effects:
     *     Writes mod/config/presets/<name>.properties.
     *
     * Raises:
     *     IOException
     *         When the file cannot be written.
     */
    private String savePreset(
            HttpExchange exchange
    ) throws IOException {
        Map<String, String> form = parseQuery(readBody(exchange));
        Map<String, String> values = parseQuery(form.getOrDefault("values", ""));
        String name = safeName(form.getOrDefault("name", ""));
        String version = DeltaSettings.load(configFile).asMap().getOrDefault("lab.config_version", "?");
        String time = ZonedDateTime.now(zone).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));

        Path folder = presetFolder();
        Files.createDirectories(folder);

        Path file = folder.resolve(name + ".properties");
        StringBuilder text = new StringBuilder();

        text.append("# Delta Lab preset \"").append(name).append("\" saved ").append(time).append('\n');
        text.append("# Config version ").append(version).append(". Keys not listed use delta-lab.properties.\n");

        for (Map.Entry<String, String> entry : values.entrySet()) {
            text.append(entry.getKey()).append(" = ").append(entry.getValue()).append('\n');
        }

        Files.writeString(file, text.toString(), StandardCharsets.UTF_8);

        return projectRoot.relativize(file).toString().replace('\\', '/');
    }

    /**
     * Read one preset.
     *
     * Args:
     *     name
     *         Preset name.
     *
     * Returns:
     *     Its key/value pairs.
     *
     * Side effects:
     *     Reads the preset file.
     *
     * Raises:
     *     IOException
     *         When the preset does not exist or cannot be read.
     */
    private Map<String, String> loadPreset(
            String name
    ) throws IOException {
        Path file = presetFolder().resolve(safeName(name) + ".properties");

        return DeltaSettings.load(file).asMap();
    }

    /**
     * Names of all saved presets.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Preset names, sorted.
     *
     * Side effects:
     *     Lists the presets folder.
     *
     * Raises:
     *     IOException
     *         When the folder cannot be listed.
     */
    private List<String> presetNames() throws IOException {
        List<String> names = new ArrayList<>();

        if (!Files.isDirectory(presetFolder())) {
            return names;
        }

        try (var stream = Files.list(presetFolder())) {
            stream.map(file -> file.getFileName().toString())
                    .filter(name -> name.endsWith(".properties"))
                    .map(name -> name.substring(0, name.length() - ".properties".length()))
                    .sorted()
                    .forEach(names::add);
        }

        return names;
    }

    /**
     * Worlds in the configured saves folder.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Folder names that contain a level.dat, sorted.
     *
     * Side effects:
     *     Reads the export config and lists the saves folder.
     *
     * Raises:
     *     IOException
     *         When the config cannot be read.
     */
    private List<String> worldNames() throws IOException {
        Path saves = Path.of(DeltaSettings.load(exportConfigFile).text("export.saves_folder"));
        List<String> names = new ArrayList<>();

        if (!Files.isDirectory(saves)) {
            return names;
        }

        try (var stream = Files.list(saves)) {
            stream.filter(folder -> Files.exists(folder.resolve("level.dat")))
                    .map(folder -> folder.getFileName().toString())
                    .sorted()
                    .forEach(names::add);
        }

        return names;
    }

    /**
     * Export one delta as a data pack, and copy it into a world when one is chosen.
     *
     * Args:
     *     exchange
     *         The HTTP exchange (form: seed, overrides, direction, world).
     *
     * Returns:
     *     JSON with the export name, sizes, tile count, folders and the in-game command.
     *
     * Side effects:
     *     Writes the data pack into exports/ and, when a world is given, into that world's
     *     datapacks folder.
     *
     * Raises:
     *     IOException
     *         When generating or writing fails.
     */
    private String exportDelta(
            HttpExchange exchange
    ) throws IOException {
        Map<String, String> form = parseQuery(readBody(exchange));
        Map<String, String> overrides = parseQuery(form.getOrDefault("overrides", ""));
        long seed = Long.parseLong(form.get("seed"));
        String direction = form.getOrDefault("direction", "south");
        String world = form.getOrDefault("world", "");

        DeltaSettings settings = DeltaSettings.load(configFile).withOverrides(overrides);
        DeltaSettings exportSettings = DeltaSettings.load(exportConfigFile);
        DeltaGenerator.Result result = new DeltaGenerator(settings).generate(seed);

        String suffix = overrides.isEmpty() ? "" : "_" + Integer.toHexString(new TreeMap<>(overrides).hashCode() & 0xFFFFFF);
        String name = ("seed_" + seed + suffix + "_" + direction).toLowerCase().replaceAll("[^a-z0-9_]", "_");
        String packName = exportSettings.text("export.datapack_name");

        Path datapack = projectRoot.resolve("exports").resolve(packName);
        MinecraftExporter.Report report = new MinecraftExporter(new BlockPalette(exportSettings)).export(result, name, direction, datapack);

        String copiedTo = "";

        if (!world.isBlank()) {
            if (!worldNames().contains(world)) {
                throw new IOException("Unknown world: " + world);
            }

            Path saves = Path.of(exportSettings.text("export.saves_folder"));
            Path target = saves.resolve(world).resolve("datapacks").resolve(packName);
            copyExport(datapack, target, name);
            copiedTo = target.toString();
        }

        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("name", report.name());
        answer.put("passed", result.report().passed());
        answer.put("size", report.width() + " x " + report.length() + " blocks, " + report.height() + " high");
        answer.put("tiles", report.tiles());
        answer.put("blocks", report.blocks());
        answer.put("exportFolder", datapack.toString());
        answer.put("copiedTo", copiedTo);
        answer.put("command", report.command());

        return Json.encode(answer);
    }

    /**
     * Copy one export (plus pack.mcmeta) from the project's data pack into a world's.
     *
     * Args:
     *     source
     *         The project's data pack folder.
     *     target
     *         The world's data pack folder.
     *     name
     *         Export name.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Creates folders and copies files, replacing an older copy of the same export.
     *
     * Raises:
     *     IOException
     *         When copying fails.
     */
    private static void copyExport(
            Path source,
            Path target,
            String name
    ) throws IOException {
        Files.createDirectories(target);
        Files.copy(source.resolve("pack.mcmeta"), target.resolve("pack.mcmeta"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);

        for (String part : new String[] {"data/lithodeltas/structure/" + name, "data/lithodeltas/function/" + name}) {
            Path from = source.resolve(part);
            Path to = target.resolve(part);
            Files.createDirectories(to);

            try (var stream = Files.list(from)) {
                for (Path file : stream.toList()) {
                    Files.copy(file, to.resolve(file.getFileName().toString()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    /**
     * Names of the approved concept images.
     *
     * Args:
     *     None
     *
     * Returns:
     *     PNG file names in approved-concepts/, sorted.
     *
     * Side effects:
     *     Lists the folder.
     *
     * Raises:
     *     IOException
     *         When the folder cannot be listed.
     */
    private List<String> approvedNames() throws IOException {
        Path folder = projectRoot.resolve("approved-concepts");
        List<String> names = new ArrayList<>();

        if (!Files.isDirectory(folder)) {
            return names;
        }

        try (var stream = Files.list(folder)) {
            stream.map(file -> file.getFileName().toString())
                    .filter(name -> name.toLowerCase().endsWith(".png"))
                    .sorted()
                    .forEach(names::add);
        }

        return names;
    }

    /**
     * Send one approved concept image.
     *
     * Args:
     *     exchange
     *         The HTTP exchange.
     *     rawName
     *         URL-encoded file name.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Reads the image and sends it.
     *
     * Raises:
     *     IOException
     *         When the response cannot be sent.
     */
    private void sendApproved(
            HttpExchange exchange,
            String rawName
    ) throws IOException {
        String name = URLDecoder.decode(rawName, StandardCharsets.UTF_8);

        if (!approvedNames().contains(name)) {
            send(exchange, 404, "text/plain", "Not found".getBytes(StandardCharsets.UTF_8));
            return;
        }

        byte[] image = Files.readAllBytes(projectRoot.resolve("approved-concepts").resolve(name));
        send(exchange, 200, "image/png", image);
    }

    /**
     * Send a file packaged inside the jar.
     *
     * Args:
     *     exchange
     *         The HTTP exchange.
     *     resource
     *         Resource path inside the jar.
     *     type
     *         Content type.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Sends the response.
     *
     * Raises:
     *     IOException
     *         When the resource is missing or cannot be sent.
     */
    private void sendResource(
            HttpExchange exchange,
            String resource,
            String type
    ) throws IOException {
        try (InputStream input = DeltaLab.class.getResourceAsStream(resource)) {
            if (input == null) {
                throw new IOException("Missing resource " + resource);
            }

            send(exchange, 200, type, input.readAllBytes());
        }
    }

    /**
     * Send a response.
     *
     * Args:
     *     exchange
     *         The HTTP exchange.
     *     status
     *         HTTP status code.
     *     type
     *         Content type.
     *     body
     *         Response bytes.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes and closes the response.
     *
     * Raises:
     *     IOException
     *         When writing fails.
     */
    private static void send(
            HttpExchange exchange,
            int status,
            String type,
            byte[] body
    ) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, body.length);

        try (OutputStream output = exchange.getResponseBody()) {
            output.write(body);
        }
    }

    /**
     * Read a request body as text.
     *
     * Args:
     *     exchange
     *         The HTTP exchange.
     *
     * Returns:
     *     The body text.
     *
     * Side effects:
     *     Consumes the request body.
     *
     * Raises:
     *     IOException
     *         When reading fails.
     */
    private static String readBody(
            HttpExchange exchange
    ) throws IOException {
        try (InputStream input = exchange.getRequestBody()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * Parse a URL query or form body.
     *
     * Args:
     *     raw
     *         Text like "a=1&b=two" (may be null).
     *
     * Returns:
     *     Decoded key/value pairs.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    static Map<String, String> parseQuery(
            String raw
    ) {
        Map<String, String> result = new TreeMap<>();

        if (raw == null || raw.isEmpty()) {
            return result;
        }

        for (String pair : raw.split("&")) {
            int split = pair.indexOf('=');

            if (split <= 0) {
                continue;
            }

            String key = URLDecoder.decode(pair.substring(0, split), StandardCharsets.UTF_8);
            String value = URLDecoder.decode(pair.substring(split + 1), StandardCharsets.UTF_8);

            result.put(key, value);
        }

        return result;
    }

    /**
     * Open the default browser, if the system allows it.
     *
     * Args:
     *     address
     *         URL to open.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Opens a browser window, or prints a hint when that is not possible.
     *
     * Raises:
     *     None
     */
    private static void openInBrowser(
            String address
    ) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(address));
                return;
            }
        } catch (Exception ignored) {
            // Fall through to the hint below.
        }

        System.out.println("Open " + address + " in your browser.");
    }
}

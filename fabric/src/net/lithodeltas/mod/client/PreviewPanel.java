package net.lithodeltas.mod.client;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

import com.mojang.blaze3d.platform.NativeImage;

import net.lithodeltas.delta.DeltaSettings;
import net.lithodeltas.world.DeltaPreview;
import net.lithodeltas.world.PreviewScene;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * The live delta preview on the settings screen.
 *
 * Flow:
 *     1. The screen calls request() whenever a value changes; the newest request wins.
 *     2. tick() starts the planner preview.redraw_delay_ms after the last request, on one
 *        background thread (DeltaPreview.renderLive).
 *     3. The sample delta's first planner try arrives as a draft, the finished delta after it. A
 *        recorded delta only arrives finished; until then the last picture stays. Each picture
 *        is copied into a texture on the game thread and drawn by draw().
 *     4. A newer request makes the running job stop at its next try; close() stops everything.
 */
final class PreviewPanel {

    /** What the panel shows right now. */
    enum Status { WAITING, DRAWING, DRAFT, DONE, FAILED }

    private static final Identifier TEXTURE = Identifier.parse("lithodeltas:menu_preview");

    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "lithodeltas menu preview");
        thread.setDaemon(true);

        return thread;
    });
    private final AtomicLong newest = new AtomicLong();
    private final DynamicTexture texture;
    private final int size;

    private DeltaSettings[] pending;
    private PreviewScene pendingScene;
    private long pendingSince;
    private volatile Status status = Status.WAITING;
    private volatile DeltaPreview.Picture shown;
    private volatile String error = "";
    private boolean closed;

    /**
     * Create the panel and its texture.
     *
     * Args:
     *     size
     *         Picture side in pixels (preview.size).
     *
     * Returns:
     *     A new panel.
     *
     * Side effects:
     *     Registers a texture with the game's texture manager.
     *
     * Raises:
     *     None
     */
    PreviewPanel(
            int size
    ) {
        this.size = size;
        this.texture = new DynamicTexture(() -> "lithodeltas menu preview", new NativeImage(size, size, false));
        Minecraft.getInstance().getTextureManager().register(TEXTURE, texture);
    }

    /**
     * Ask for a new preview with these settings (replaces any earlier request).
     *
     * Args:
     *     lab
     *         Lab settings as currently set on the screen.
     *     world
     *         World settings as currently set on the screen.
     *     preview
     *         The preview.* settings (with the screen's zoom and seed).
     *     scene
     *         A recorded real delta to plan and place (/lithodeltas capture), or null for the
     *         sample delta.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Stops the running job at its next try; remembers the request.
     *
     * Raises:
     *     None
     */
    void request(
            DeltaSettings lab,
            DeltaSettings world,
            DeltaSettings preview,
            PreviewScene scene
    ) {
        newest.incrementAndGet();
        pending = new DeltaSettings[] {lab, world, preview};
        pendingScene = scene;
        pendingSince = System.currentTimeMillis();
        status = Status.WAITING;
    }

    /**
     * Start the newest request once it is old enough (call every screen tick).
     *
     * Args:
     *     delayMillis
     *         preview.redraw_delay_ms.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May start a background job.
     *
     * Raises:
     *     None
     */
    void tick(
            long delayMillis
    ) {
        if (pending == null || closed || System.currentTimeMillis() - pendingSince < delayMillis) {
            return;
        }

        DeltaSettings[] job = pending;
        PreviewScene scene = pendingScene;
        long id = newest.get();
        pending = null;
        status = Status.DRAWING;
        worker.submit(() -> run(job, scene, id));
    }

    /**
     * The background job: plan and draw, handing each picture to the game thread.
     *
     * Args:
     *     job
     *         {lab, world, preview} settings.
     *     scene
     *         The recorded delta, or null for the sample delta.
     *     id
     *         The request number; the job stops when a newer one exists.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Schedules texture uploads on the game thread.
     *
     * Raises:
     *     None (failures are shown on the panel).
     */
    private void run(
            DeltaSettings[] job,
            PreviewScene scene,
            long id
    ) {
        java.util.function.Consumer<DeltaPreview.Picture> hand = picture -> Minecraft.getInstance().execute(() -> show(picture, id));
        java.util.function.BooleanSupplier stop = () -> closed || newest.get() != id;

        try {
            if (scene != null) {
                DeltaPreview.renderScene(job[0], job[1], job[2], scene, hand, stop);
            } else {
                DeltaPreview.renderLive(job[0], job[1], job[2], hand, stop);
            }
        } catch (RuntimeException failure) {
            Minecraft.getInstance().execute(() -> {
                if (newest.get() == id) {
                    error = String.valueOf(failure.getMessage());
                    status = Status.FAILED;
                }
            });
        }
    }

    /**
     * Copy a picture into the texture (game thread).
     *
     * Args:
     *     picture
     *         The picture.
     *     id
     *         Its request number; older pictures are dropped.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Uploads the texture.
     *
     * Raises:
     *     None
     */
    private void show(
            DeltaPreview.Picture picture,
            long id
    ) {
        if (closed || newest.get() != id || picture.size() != size) {
            return;
        }

        NativeImage pixels = texture.getPixels();

        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                pixels.setPixel(x, y, picture.argb()[y * size + x]);
            }
        }

        texture.upload();
        shown = picture;
        status = picture.draft() ? Status.DRAFT : Status.DONE;
    }

    /**
     * Draw the picture into a square on the screen.
     *
     * Args:
     *     graphics
     *         The screen's drawing target.
     *     x
     *         Left edge.
     *     y
     *         Top edge.
     *     side
     *         Square side in GUI units.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Draws.
     *
     * Raises:
     *     None
     */
    void draw(
            GuiGraphicsExtractor graphics,
            int x,
            int y,
            int side
    ) {
        if (shown == null) {
            return;
        }

        graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, x, y, 0, 0, side, side, size, size, size, size);
    }

    /**
     * What the panel shows right now.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The status.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    Status status() {
        return status;
    }

    /**
     * The picture shown, if any.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The picture, or null before the first one.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    DeltaPreview.Picture shown() {
        return shown;
    }

    /**
     * The last error message (status FAILED).
     *
     * Args:
     *     None
     *
     * Returns:
     *     The message.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    String error() {
        return error;
    }

    /**
     * Stop all work and free the texture (when the screen closes).
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Stops the worker thread; releases the texture.
     *
     * Raises:
     *     None
     */
    void close() {
        closed = true;
        newest.incrementAndGet();
        worker.shutdownNow();
        Minecraft.getInstance().getTextureManager().release(TEXTURE);
    }
}

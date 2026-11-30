package net.lithodeltas.mod.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import net.fabricmc.loader.api.FabricLoader;
import net.lithodeltas.delta.DeltaSettings;
import net.lithodeltas.menu.FuzzySearch;
import net.lithodeltas.menu.MenuEntry;
import net.lithodeltas.menu.MenuSpec;
import net.lithodeltas.menu.MenuState;
import net.lithodeltas.mod.DeltaWorld;
import net.lithodeltas.mod.LithoDeltasMod;
import net.lithodeltas.world.DeltaPreview;
import net.lithodeltas.world.PreviewScene;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * The mod's settings screen (design 1, approved in message 388).
 *
 * Layout: title and Preset / Save as preset / Reset all at the top; one search box over all
 * tabs; settings on the left (tabs River, Delta, Look, Finding deltas; groups; slider, value
 * box and a reset arrow per row; the hovered setting's description below); the live preview
 * on the right; Cancel and Save at the bottom. Nothing is written until Save.
 * Every size, colour and text comes from menu.properties.
 */
final class DeltaScreen extends Screen {

    private static final Identifier ICON = Identifier.parse("lithodeltas:icon.png");
    private static final String SEED_VIEWER_SCREEN = "net.acenia.seedviewer.client.screen.SeedViewerScreen";

    private final Screen parent;
    private final DeltaSettings menu = DeltaMenu.bundled("menu.properties");
    private final MenuSpec spec = MenuSpec.parse(menu);
    private final MenuState state;
    private final FuzzySearch search = new FuzzySearch(menu);
    private final List<Long> seeds = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    private final List<Overlay> overlay = new ArrayList<>();
    private final java.util.Set<String> notShown = new java.util.HashSet<>();
    private final PreviewScene scene;
    private final String sceneNote;

    private PreviewPanel preview;
    private String tab;
    private String presetName;
    private String searchText = "";
    private String message = "";
    private long messageUntil;
    private int scroll;
    private int seedIndex;
    private boolean zoomDelta;
    private boolean presetsOpen;
    private boolean savingAs;
    private String flashId = "";
    private long flashUntil;

    private Layout layout;
    private EditBox searchBox;
    private EditBox nameBox;
    private Button presetButton;

    /**
     * One setting row: its entry and widgets, and where it sits in the scrolled list.
     *
     * Args:
     *     entry
     *         The setting (null for a group header).
     *     group
     *         Group name (for headers).
     *     top
     *         Offset from the top of the list, before scrolling.
     *     height
     *         Row height.
     */
    private static final class Row {
        final MenuEntry entry;
        final String group;
        final int top;
        final int height;
        SettingSlider slider;
        EditBox value;
        Button choice;
        Button reset;

        Row(MenuEntry entry, String group, int top, int height) {
            this.entry = entry;
            this.group = group;
            this.top = top;
            this.height = height;
        }
    }

    /**
     * One clickable line of an overlay list (preset menu or search results).
     *
     * Args:
     *     x, y, width, height
     *         Where it is drawn.
     *     first
     *         Main text.
     *     second
     *         Second line (search path) or empty.
     *     action
     *         What a click does.
     */
    private record Overlay(int x, int y, int width, int height, String first, String second, Runnable action) {
    }

    /**
     * Screen areas in GUI units, worked out from the window size.
     */
    private record Layout(
            int margin, int gap, int leftX, int leftWidth, int rightX, int rightWidth,
            int bodyTop, int bodyBottom, int listTop, int listBottom, int descriptionTop
    ) {
    }

    /**
     * Open the screen.
     *
     * Args:
     *     parent
     *         Screen to return to.
     *
     * Returns:
     *     A new screen.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalStateException
     *         When a bundled file is missing.
     */
    DeltaScreen(
            Screen parent
    ) {
        super(Component.literal("River & Deltas"));
        this.parent = parent;

        DeltaWorld.Settings current = LithoDeltasMod.settings();
        this.state = new MenuState(spec, current.world(), current.lab(), DeltaMenu.defaults("world"), DeltaMenu.defaults("lab"));
        this.tab = spec.tabs().get(0);
        this.presetName = text("menu.text.preset_none");
        this.zoomDelta = menu.text("preview.zoom").trim().equals("delta");

        for (String seed : menu.text("preview.seeds").split(",")) {
            seeds.add(Long.parseLong(seed.trim()));
        }

        PreviewScene loaded = null;
        String note = text("menu.text.no_recording");
        java.nio.file.Path file = LithoDeltasMod.configFolder().resolve(current.world().text("capture.file").trim());

        if (java.nio.file.Files.exists(file)) {
            try {
                loaded = PreviewScene.load(file);
                note = String.format(Locale.ROOT, text("menu.text.recorded"), loaded.label());
            } catch (java.io.IOException | RuntimeException failure) {
                note = String.format(Locale.ROOT, text("menu.text.recording_error"), failure.getMessage());
            }
        }

        this.scene = loaded;
        this.sceneNote = note;
        addKeys(notShown, "preview.not_shown");

        if (scene == null) {
            addKeys(notShown, "preview.not_shown_without_recording");
        }
    }

    /**
     * Add the keys of a comma-separated menu.properties list to a set.
     *
     * Args:
     *     target
     *         The set.
     *     key
     *         The list's key.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Adds to the set.
     *
     * Raises:
     *     IllegalArgumentException
     *         When the key is missing.
     */
    private void addKeys(
            java.util.Set<String> target,
            String key
    ) {
        for (String part : menu.text(key).split(",")) {
            if (!part.isBlank()) {
                target.add(part.trim());
            }
        }
    }

    // ------------------------------------------------------------------ building

    @Override
    protected void init() {
        layout = layout();
        rows.clear();

        if (preview == null) {
            preview = new PreviewPanel(menu.integer("preview.size"));
            requestPreview();
        }

        addTopBar();
        addSearch();
        addTabs();
        addRows();
        addPreviewButtons();
        addBottomBar();
        placeRows();
    }

    /**
     * Work out the screen areas from the window size.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The layout.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private Layout layout() {
        int margin = num("layout.margin");
        int gap = num("layout.gap");
        int inner = width - 2 * margin - gap;
        int leftWidth = (int) Math.round(inner * menu.num("layout.left_share"));
        int bodyTop = margin + num("layout.top_height") + gap + num("layout.search_height") + gap;
        int bodyBottom = height - margin - num("layout.bottom_height") - gap;
        int listTop = bodyTop + num("layout.tab_height") + 2;
        int descriptionTop = bodyBottom - num("layout.description_height");

        return new Layout(margin, gap, margin, leftWidth, margin + leftWidth + gap, inner - leftWidth,
                bodyTop, bodyBottom, listTop, descriptionTop - 2, descriptionTop);
    }

    /**
     * Preset menu button, Save as preset (or the name box while saving), Reset all.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Adds widgets.
     *
     * Raises:
     *     None
     */
    private void addTopBar() {
        int height = num("layout.button_height");
        int y = layout.margin() + (num("layout.top_height") - height) / 2;
        int right = width - layout.margin();

        String resetText = text("menu.text.reset_all");
        int resetWidth = font.width(resetText) + 16;
        right -= resetWidth;
        addRenderableWidget(Button.builder(Component.literal(resetText), button -> confirmResetAll())
                .bounds(right, y, resetWidth, height).build());

        right -= layout.gap();

        if (savingAs) {
            String okText = text("menu.text.save_as_ok");
            int okWidth = font.width(okText) + 16;
            right -= okWidth;
            addRenderableWidget(Button.builder(Component.literal(okText), button -> savePreset())
                    .bounds(right, y, okWidth, height).build());
            right -= layout.gap() + 100;
            nameBox = new EditBox(font, right, y, 100, height, Component.literal(text("menu.text.save_as_hint")));
            nameBox.setHint(Component.literal(text("menu.text.save_as_hint")));
            nameBox.setMaxLength(40);
            addRenderableWidget(nameBox);
            setInitialFocus(nameBox);
        } else {
            String saveAsText = text("menu.text.save_as");
            int saveAsWidth = font.width(saveAsText) + 16;
            right -= saveAsWidth;
            addRenderableWidget(Button.builder(Component.literal(saveAsText), button -> startSaveAs())
                    .bounds(right, y, saveAsWidth, height).build());
        }

        right -= layout.gap();
        String presetText = String.format(Locale.ROOT, text("menu.text.preset"), presetName) + " ▾";
        int presetWidth = Math.max(110, font.width(presetText) + 16);
        right -= presetWidth;
        presetButton = addRenderableWidget(Button.builder(Component.literal(presetText), button -> togglePresets())
                .bounds(right, y, presetWidth, height).build());
    }

    /**
     * The search box over the left panel.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Adds a widget.
     *
     * Raises:
     *     None
     */
    private void addSearch() {
        int y = layout.margin() + num("layout.top_height") + layout.gap();
        searchBox = new EditBox(font, layout.leftX(), y, layout.leftWidth(), num("layout.search_height"),
                Component.literal(text("menu.text.search_hint")));
        searchBox.setHint(Component.literal(text("menu.text.search_hint")));
        searchBox.setMaxLength(60);
        searchBox.setValue(searchText);
        searchBox.setResponder(value -> {
            searchText = value;
            placeRows();
        });
        addRenderableWidget(searchBox);
    }

    /**
     * One button per tab.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Adds widgets.
     *
     * Raises:
     *     None
     */
    private void addTabs() {
        int x = layout.leftX() + 4;
        int y = layout.bodyTop() + 1;

        for (String name : spec.tabs()) {
            int tabWidth = font.width(name) + 14;
            Button button = Button.builder(Component.literal(name), pressed -> showTab(name))
                    .bounds(x, y, tabWidth, num("layout.tab_height") - 2).build();
            button.active = !name.equals(tab);
            addRenderableWidget(button);
            x += tabWidth + 2;
        }
    }

    /**
     * The rows of the current tab: a header per group, then slider, value box and reset arrow
     * (or a choice button) per setting.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Adds widgets.
     *
     * Raises:
     *     None
     */
    private void addRows() {
        int top = 0;
        String group = null;

        for (MenuEntry entry : spec.inTab(tab)) {
            if (!entry.group().equals(group)) {
                group = entry.group();
                rows.add(new Row(null, group, top, num("layout.group_height")));
                top += num("layout.group_height");
            }

            Row row = new Row(entry, group, top, num("layout.row_height"));
            addRowWidgets(row);
            rows.add(row);
            top += row.height;
        }
    }

    /**
     * The widgets of one setting row (positions are set by placeRows()).
     *
     * Args:
     *     row
     *         The row.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Adds widgets.
     *
     * Raises:
     *     None
     */
    private void addRowWidgets(
            Row row
    ) {
        MenuEntry entry = row.entry;
        int height = num("layout.button_height") - 2;

        if (entry.isChoice()) {
            row.choice = addRenderableWidget(Button.builder(Component.literal(state.text(entry)), button -> nextOption(row))
                    .bounds(0, 0, num("layout.slider_width") + num("layout.gap") + num("layout.value_width"), height).build());
        } else {
            row.slider = addRenderableWidget(new SettingSlider(0, 0, num("layout.slider_width"), height, entry, state,
                    () -> sliderMoved(row)));
            row.value = new EditBox(font, 0, 0, num("layout.value_width"), height, Component.literal(entry.label()));
            row.value.setValue(state.text(entry));
            row.value.setResponder(typed -> valueTyped(row, typed));
            addRenderableWidget(row.value);
        }

        String back = String.format(Locale.ROOT, text("menu.text.reset_one"), state.defaultText(entry));
        row.reset = addRenderableWidget(Button.builder(Component.literal("↺"), button -> resetRow(row))
                .bounds(0, 0, num("layout.reset_width"), height).tooltip(Tooltip.create(Component.literal(back))).build());
    }

    /**
     * Zoom, Other delta and (with Seed Viewer installed) Open map.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Adds widgets.
     *
     * Raises:
     *     None
     */
    private void addPreviewButtons() {
        int height = num("layout.button_height");
        int y = layout.bodyTop() + 3;
        int right = layout.rightX() + layout.rightWidth() - 4;

        if (scene == null) {
            String otherText = text("menu.text.other_delta");
            int otherWidth = font.width(otherText) + 14;
            right -= otherWidth;
            addRenderableWidget(Button.builder(Component.literal(otherText), button -> otherDelta())
                    .bounds(right, y, otherWidth, height).build());
        }

        String zoomText = text(zoomDelta ? "menu.text.zoom_delta" : "menu.text.zoom_whole");
        int zoomWidth = Math.max(font.width(text("menu.text.zoom_delta")), font.width(text("menu.text.zoom_whole"))) + 14;
        right -= zoomWidth + 4;
        addRenderableWidget(Button.builder(Component.literal(zoomText), button -> toggleZoom())
                .bounds(right, y, zoomWidth, height).build());

        if (FabricLoader.getInstance().isModLoaded("seedviewer")) {
            String mapText = text("menu.text.open_map");
            int mapWidth = font.width(mapText) + 14;
            int mapX = layout.rightX() + layout.rightWidth() - 4 - mapWidth;
            int mapY = layout.bodyBottom() - 4 - height;
            Button map = Button.builder(Component.literal(mapText), button -> openMap())
                    .bounds(mapX, mapY, mapWidth, height).build();
            map.active = minecraft.level != null;

            if (!map.active) {
                map.setTooltip(Tooltip.create(Component.literal(text("menu.text.open_map_need_world"))));
            }

            addRenderableWidget(map);
        }
    }

    /**
     * Cancel and Save.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Adds widgets.
     *
     * Raises:
     *     None
     */
    private void addBottomBar() {
        int height = num("layout.button_height");
        int y = height() - layout.margin() - height;
        int right = width - layout.margin();
        int buttonWidth = 70;

        right -= buttonWidth;
        addRenderableWidget(Button.builder(Component.literal(text("menu.text.save")), button -> saveAndClose())
                .bounds(right, y, buttonWidth, height).build());
        right -= layout.gap() + buttonWidth;
        addRenderableWidget(Button.builder(Component.literal(text("menu.text.cancel")), button -> onClose())
                .bounds(right, y, buttonWidth, height).build());
    }

    /**
     * Put every row's widgets at their scrolled position; hide rows outside the list area and
     * all rows while the search results or the preset menu cover the list.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Moves and shows or hides widgets; rebuilds the overlay lists.
     *
     * Raises:
     *     None
     */
    private void placeRows() {
        if (layout == null) {
            return;
        }

        scroll = Math.max(0, Math.min(scroll, maxScroll()));
        boolean searching = !searchText.isBlank();
        int right = layout.leftX() + layout.leftWidth() - 6;

        for (Row row : rows) {
            if (row.entry == null) {
                continue;
            }

            int y = layout.listTop() + row.top - scroll + (row.height - num("layout.button_height") + 2) / 2;
            boolean inside = y >= layout.listTop() && y + row.height <= layout.listBottom() + 4;
            boolean visible = inside && !searching;
            int resetX = right - num("layout.reset_width");
            int valueX = resetX - 4 - num("layout.value_width");
            int sliderX = valueX - 4 - num("layout.slider_width");

            row.reset.setX(resetX);
            row.reset.setY(y);
            row.reset.visible = visible && !state.isDefault(row.entry);

            if (row.choice != null) {
                row.choice.setX(sliderX);
                row.choice.setY(y);
                row.choice.visible = visible;
                row.choice.setMessage(Component.literal(state.text(row.entry)));
            } else {
                row.slider.setX(sliderX);
                row.slider.setY(y);
                row.slider.visible = visible;
                row.value.setX(valueX);
                row.value.setY(y);
                row.value.setVisible(visible);
            }
        }

        buildOverlay();
    }

    /**
     * How far the list can scroll.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Pixels.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private int maxScroll() {
        int total = rows.isEmpty() ? 0 : rows.get(rows.size() - 1).top + rows.get(rows.size() - 1).height;

        return Math.max(0, total - (layout.listBottom() - layout.listTop()));
    }

    // ------------------------------------------------------------------ actions

    /**
     * Switch tab (keeps all edits).
     *
     * Args:
     *     name
     *         Tab name.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Rebuilds the widgets.
     *
     * Raises:
     *     None
     */
    private void showTab(
            String name
    ) {
        tab = name;
        scroll = 0;
        rebuildWidgets();
    }

    /**
     * A slider moved: show the value in the box and redraw the preview.
     *
     * Args:
     *     row
     *         The row.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Updates the value box; requests a preview.
     *
     * Raises:
     *     None
     */
    private void sliderMoved(
            Row row
    ) {
        row.value.setResponder(typed -> { });
        row.value.setValue(state.text(row.entry));
        row.value.setResponder(typed -> valueTyped(row, typed));
        changed();
    }

    /**
     * A value was typed: use it when it is a number (kept within range).
     *
     * Args:
     *     row
     *         The row.
     *     typed
     *         The text in the box.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Updates the edit state and the slider; requests a preview.
     *
     * Raises:
     *     None
     */
    private void valueTyped(
            Row row,
            String typed
    ) {
        try {
            state.setNumber(row.entry, Double.parseDouble(typed.trim()));
            row.slider.follow();
            changed();
        } catch (NumberFormatException notYet) {
            // the player is still typing; keep the last valid value
        }
    }

    /**
     * Step a choice setting to its next option.
     *
     * Args:
     *     row
     *         The row.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Updates the edit state; requests a preview.
     *
     * Raises:
     *     None
     */
    private void nextOption(
            Row row
    ) {
        List<String> options = row.entry.options();
        int next = (options.indexOf(state.text(row.entry)) + 1) % options.size();
        state.setChoice(row.entry, options.get(next));
        changed();
    }

    /**
     * Put one setting back to its default.
     *
     * Args:
     *     row
     *         The row.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Updates the edit state and the row's widgets; requests a preview.
     *
     * Raises:
     *     None
     */
    private void resetRow(
            Row row
    ) {
        state.resetToDefault(row.entry);

        if (row.slider != null) {
            row.slider.follow();
            sliderMoved(row);
        } else {
            changed();
        }
    }

    /**
     * Something changed: refresh the rows and redraw the preview.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Moves widgets; requests a preview.
     *
     * Raises:
     *     None
     */
    private void changed() {
        placeRows();
        requestPreview();
    }

    /**
     * Ask the preview for a new picture with the values on the screen.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Requests a preview.
     *
     * Raises:
     *     None
     */
    private void requestPreview() {
        DeltaSettings settings = menu.withOverrides(Map.of(
                "preview.zoom", zoomDelta ? "delta" : "whole",
                "preview.seed", Long.toString(seeds.get(seedIndex))));

        preview.request(state.working("lab"), state.working("world"), settings, scene);
    }

    /**
     * Switch between zoom on the delta and the whole plan.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Rebuilds the widgets; requests a preview.
     *
     * Raises:
     *     None
     */
    private void toggleZoom() {
        zoomDelta = !zoomDelta;
        rebuildWidgets();
        requestPreview();
    }

    /**
     * Show the next delta seed.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Requests a preview.
     *
     * Raises:
     *     None
     */
    private void otherDelta() {
        seedIndex = (seedIndex + 1) % seeds.size();
        requestPreview();
    }

    /**
     * Open Seed Viewer's map (only in a world; unsaved changes are kept in this screen's
     * state only while it is open).
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Replaces this screen with Seed Viewer's.
     *
     * Raises:
     *     None (a missing or changed Seed Viewer shows a message instead).
     */
    private void openMap() {
        try {
            Screen map = (Screen) Class.forName(SEED_VIEWER_SCREEN).getConstructor().newInstance();
            minecraft.gui.setScreen(map);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            flashMessage(text("menu.text.open_map_need_world"));
        }
    }

    /**
     * Open or close the preset menu.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Rebuilds the overlay.
     *
     * Raises:
     *     None
     */
    private void togglePresets() {
        presetsOpen = !presetsOpen;
        buildOverlay();
    }

    /**
     * Apply a preset (or the defaults) to the screen; nothing is saved until Save.
     *
     * Args:
     *     name
     *         Preset name, or null for the defaults.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Changes the edit state; rebuilds the widgets; requests a preview.
     *
     * Raises:
     *     None
     */
    private void applyPreset(
            String name
    ) {
        if (name == null) {
            state.resetAll();
            presetName = text("menu.text.preset_defaults");
        } else {
            state.applyPreset(Presets.read(name));
            presetName = name;
        }

        presetsOpen = false;
        rebuildWidgets();
        requestPreview();
    }

    /**
     * Ask before putting everything back to the defaults.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Shows a confirmation screen, then returns here.
     *
     * Raises:
     *     None
     */
    private void confirmResetAll() {
        minecraft.gui.setScreen(new ConfirmScreen(yes -> {
            if (yes) {
                applyPreset(null);
            }

            minecraft.gui.setScreen(this);
        }, Component.literal(text("menu.text.reset_all_title")), Component.literal(text("menu.text.reset_all_question"))));
    }

    /**
     * Show the preset name box instead of the Save as preset button.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Rebuilds the widgets.
     *
     * Raises:
     *     None
     */
    private void startSaveAs() {
        savingAs = true;
        presetsOpen = false;
        rebuildWidgets();
    }

    /**
     * Save the values on the screen as a preset with the typed name.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes a preset file; rebuilds the widgets.
     *
     * Raises:
     *     None
     */
    private void savePreset() {
        String name = nameBox.getValue().trim();

        if (!Presets.validName(name)) {
            flashMessage(text("menu.text.bad_name"));
            return;
        }

        if (Presets.save(name, spec, state.presetValues())) {
            presetName = name;
            flashMessage(String.format(Locale.ROOT, text("menu.text.saved_preset"), name));
        }

        savingAs = false;
        rebuildWidgets();
    }

    /**
     * Save the changes and go back.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes the config files; reloads the settings; closes the screen.
     *
     * Raises:
     *     None
     */
    private void saveAndClose() {
        DeltaMenu.save(state.changes());
        onClose();
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    /**
     * Stop the preview when the screen goes away (also while the Reset all question shows; the
     * preview restarts when the screen comes back, and the edits are kept).
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Stops the preview thread; frees its texture.
     *
     * Raises:
     *     None
     */
    @Override
    public void removed() {
        if (preview != null) {
            preview.close();
            preview = null;
        }
    }

    @Override
    public void tick() {
        if (preview != null) {
            preview.tick(menu.integer("preview.redraw_delay_ms"));
        }
    }

    /**
     * Show a short message next to the search box.
     *
     * Args:
     *     text
     *         The message.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Sets the message for a few seconds.
     *
     * Raises:
     *     None
     */
    private void flashMessage(
            String text
    ) {
        message = text;
        messageUntil = System.currentTimeMillis() + 4000;
    }

    // ------------------------------------------------------------------ overlays and input

    /**
     * Rebuild the clickable overlay lines: the preset menu when open, else the search results.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Replaces the overlay list.
     *
     * Raises:
     *     None
     */
    private void buildOverlay() {
        overlay.clear();

        if (presetsOpen && presetButton != null) {
            int x = presetButton.getX();
            int y = presetButton.getY() + presetButton.getHeight() + 1;
            int lineHeight = font.lineHeight + 6;
            int overlayWidth = presetButton.getWidth();

            for (String name : Presets.names()) {
                overlay.add(new Overlay(x, y, overlayWidth, lineHeight, name, "", () -> applyPreset(name)));
                y += lineHeight;
            }

            overlay.add(new Overlay(x, y, overlayWidth, lineHeight, text("menu.text.preset_defaults"), "", () -> applyPreset(null)));
            return;
        }

        if (searchText.isBlank() || layout == null) {
            return;
        }

        int y = layout.bodyTop() + 2;
        int lineHeight = 2 * font.lineHeight + 6;

        for (FuzzySearch.Hit hit : search.find(searchText, spec.entries())) {
            MenuEntry entry = hit.entry();
            String path = entry.tab() + " › " + entry.group() + " › " + entry.label();
            overlay.add(new Overlay(layout.leftX() + 2, y, layout.leftWidth() - 4, lineHeight, entry.label(), path,
                    () -> jumpTo(entry)));
            y += lineHeight;
        }
    }

    /**
     * Open a setting found by the search: its tab, scrolled to it, briefly highlighted.
     *
     * Args:
     *     entry
     *         The setting.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Clears the search; rebuilds the widgets.
     *
     * Raises:
     *     None
     */
    private void jumpTo(
            MenuEntry entry
    ) {
        searchText = "";
        tab = entry.tab();
        flashId = entry.id();
        flashUntil = System.currentTimeMillis() + menu.integer("layout.flash_ms");
        rebuildWidgets();

        for (Row row : rows) {
            if (row.entry != null && row.entry.id().equals(entry.id())) {
                scroll = row.top - (layout.listBottom() - layout.listTop()) / 3;
            }
        }

        placeRows();
    }

    @Override
    public boolean mouseClicked(
            MouseButtonEvent event,
            boolean doubleClick
    ) {
        for (Overlay line : overlay) {
            boolean hit = event.x() >= line.x() && event.x() < line.x() + line.width()
                    && event.y() >= line.y() && event.y() < line.y() + line.height();

            if (hit) {
                line.action().run();
                return true;
            }
        }

        if (presetsOpen && !presetButton.isMouseOver(event.x(), event.y())) {
            presetsOpen = false;
            buildOverlay();
            return true;
        }

        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(
            double mouseX,
            double mouseY,
            double scrollX,
            double scrollY
    ) {
        boolean overList = mouseX >= layout.leftX() && mouseX < layout.leftX() + layout.leftWidth()
                && mouseY >= layout.listTop() && mouseY < layout.listBottom();

        if (overList && searchText.isBlank()) {
            scroll -= (int) Math.round(scrollY * num("layout.row_height"));
            placeRows();
            return true;
        }

        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    // ------------------------------------------------------------------ drawing

    @Override
    public void extractBackground(
            GuiGraphicsExtractor graphics,
            int mouseX,
            int mouseY,
            float partialTick
    ) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);

        drawTopBar(graphics);
        drawLeftPanel(graphics, mouseX, mouseY);
        drawRightPanel(graphics);
        graphics.text(font, text("menu.text.apply_note"), layout.margin(),
                height - layout.margin() - num("layout.button_height") / 2 - font.lineHeight / 2, color("muted"), false);
    }

    @Override
    public void extractRenderState(
            GuiGraphicsExtractor graphics,
            int mouseX,
            int mouseY,
            float partialTick
    ) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);

        if (!overlay.isEmpty() || (!searchText.isBlank() && layout != null)) {
            graphics.nextStratum();
            drawOverlay(graphics, mouseX, mouseY);
        }
    }

    /**
     * Icon, title, version line, and the changes / message text.
     *
     * Args:
     *     graphics
     *         Drawing target.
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
    private void drawTopBar(
            GuiGraphicsExtractor graphics
    ) {
        int top = layout.margin();
        int iconSize = num("layout.top_height");
        graphics.blit(RenderPipelines.GUI_TEXTURED, ICON, layout.margin(), top, 0, 0, iconSize, iconSize, 512, 512, 512, 512);

        int textX = layout.margin() + iconSize + 6;
        graphics.text(font, menu.text("menu.title"), textX, top + 2, color("text"), false);
        String version = FabricLoader.getInstance().getModContainer("lithodeltas")
                .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("");
        graphics.text(font, String.format(Locale.ROOT, text("menu.text.version_line"), version), textX,
                top + 3 + font.lineHeight, color("muted"), false);

        int searchY = top + num("layout.top_height") + layout.gap();
        String note = System.currentTimeMillis() < messageUntil ? message
                : state.changeCount() == 0 ? text("menu.text.unchanged")
                : String.format(Locale.ROOT, text("menu.text.changed"), state.changeCount());
        int noteColor = System.currentTimeMillis() < messageUntil ? color("draft")
                : state.changeCount() == 0 ? color("muted") : color("changed");
        graphics.text(font, note, layout.rightX(), searchY + (num("layout.search_height") - font.lineHeight) / 2 + 1, noteColor, false);
    }

    /**
     * Left panel: background, tab underline, group headers, labels, hover and flash, and the
     * description of the hovered setting (or the tab).
     *
     * Args:
     *     graphics
     *         Drawing target.
     *     mouseX
     *         Mouse x.
     *     mouseY
     *         Mouse y.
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
    private void drawLeftPanel(
            GuiGraphicsExtractor graphics,
            int mouseX,
            int mouseY
    ) {
        int left = layout.leftX();
        int right = left + layout.leftWidth();
        panel(graphics, left, layout.bodyTop(), right, layout.bodyBottom());
        graphics.horizontalLine(left, right - 1, layout.listTop() - 2, color("panel_line"));
        graphics.horizontalLine(left, right - 1, layout.descriptionTop(), color("panel_line"));

        MenuEntry hovered = null;
        graphics.enableScissor(left, layout.listTop(), right, layout.listBottom());

        for (Row row : rows) {
            int y = layout.listTop() + row.top - scroll;

            if (row.entry == null) {
                graphics.text(font, row.group.toUpperCase(Locale.ROOT), left + 6, y + row.height - font.lineHeight - 1,
                        color("muted"), false);
                continue;
            }

            boolean over = mouseX >= left && mouseX < right && mouseY >= y && mouseY < y + row.height
                    && mouseY >= layout.listTop() && mouseY < layout.listBottom();
            boolean flashing = row.entry.id().equals(flashId) && System.currentTimeMillis() < flashUntil;

            if (flashing || over) {
                graphics.fill(left + 2, y, right - 2, y + row.height, color(flashing ? "row_flash" : "row_hover"));
            }

            if (over) {
                hovered = row.entry;
            }

            int labelWidth = (row.choice != null ? row.choice.getX() : row.slider.getX()) - left - 10;
            String label = font.plainSubstrByWidth(row.entry.label(), Math.max(10, labelWidth));
            int labelColor = state.isChanged(row.entry) ? color("changed")
                    : notShown.contains(row.entry.key()) ? color("muted") : color("text");
            graphics.text(font, label, left + 6, y + (row.height - font.lineHeight) / 2 + 1, labelColor, false);
        }

        graphics.disableScissor();
        drawDescription(graphics, hovered);
    }

    /**
     * The description box at the bottom of the left panel.
     *
     * Args:
     *     graphics
     *         Drawing target.
     *     hovered
     *         The hovered setting, or null for the tab's description.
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
    private void drawDescription(
            GuiGraphicsExtractor graphics,
            MenuEntry hovered
    ) {
        String body;

        if (hovered != null) {
            body = hovered.label() + ": " + hovered.description() + " (default " + state.defaultText(hovered) + ")";

            if (notShown.contains(hovered.key())) {
                body += " " + text("menu.text.not_in_preview");
            }
        } else {
            body = menu.text("menu.tab." + tab.replace(' ', '_'));
        }

        graphics.textWithWordWrap(font, Component.literal(body), layout.leftX() + 6, layout.descriptionTop() + 4,
                layout.leftWidth() - 12, color("muted"), false);
    }

    /**
     * Right panel: title and status, the picture, the information line and the legend.
     *
     * Args:
     *     graphics
     *         Drawing target.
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
    private void drawRightPanel(
            GuiGraphicsExtractor graphics
    ) {
        int left = layout.rightX();
        int right = left + layout.rightWidth();
        panel(graphics, left, layout.bodyTop(), right, layout.bodyBottom());

        int headerY = layout.bodyTop() + 3 + (num("layout.button_height") - font.lineHeight) / 2 + 1;
        graphics.text(font, text("menu.text.preview"), left + 6, headerY, color("text"), false);
        int statusX = left + 10 + font.width(text("menu.text.preview"));
        graphics.text(font, statusText(), statusX, headerY, statusColor(), false);

        int footer = 3 * font.lineHeight + num("layout.button_height") + 13;
        int top = layout.bodyTop() + num("layout.button_height") + 8;
        int side = Math.min(layout.rightWidth() - 12, layout.bodyBottom() - footer - top);
        int x = left + (layout.rightWidth() - side) / 2;

        if (preview != null && side > 16) {
            graphics.fill(x - 1, top - 1, x + side + 1, top + side + 1, color("panel_line"));
            preview.draw(graphics, x, top, side);
        }

        int infoY = top + side + 4;
        graphics.text(font, font.plainSubstrByWidth(sceneNote, layout.rightWidth() - 12), left + 6, infoY, color("text"), false);
        infoY += font.lineHeight + 2;
        graphics.text(font, font.plainSubstrByWidth(infoText(), layout.rightWidth() - 12), left + 6, infoY, color("muted"), false);
        drawLegend(graphics, left + 6, infoY + font.lineHeight + 3);
    }

    /**
     * The coloured legend under the preview.
     *
     * Args:
     *     graphics
     *         Drawing target.
     *     x
     *         Left edge.
     *     y
     *         Top edge.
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
    private void drawLegend(
            GuiGraphicsExtractor graphics,
            int x,
            int y
    ) {
        String[] names = text("menu.text.legend").split(",");
        String[] keys = {"sea_deep", "channel_deep", "sand", "grass_low", "marsh", "tree"};

        for (int i = 0; i < names.length && i < keys.length; i++) {
            int swatch = DeltaPreview.color(menu, keys[i]);
            graphics.fill(x, y + 1, x + 7, y + 8, swatch);
            String name = names[i].trim();
            graphics.text(font, name, x + 10, y, color("muted"), false);
            x += 16 + font.width(name);
        }
    }

    /**
     * The preview's status text.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The text.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private String statusText() {
        if (preview == null) {
            return "";
        }

        return switch (preview.status()) {
            case DONE -> text("menu.text.up_to_date");
            case DRAFT -> text("menu.text.draft");
            case FAILED -> String.format(Locale.ROOT, text("menu.text.preview_error"), preview.error());
            default -> text("menu.text.drawing");
        };
    }

    /**
     * The preview's status colour.
     *
     * Args:
     *     None
     *
     * Returns:
     *     ARGB colour.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private int statusColor() {
        if (preview == null) {
            return color("muted");
        }

        return switch (preview.status()) {
            case DONE -> color("good");
            case FAILED -> color("bad");
            default -> color("draft");
        };
    }

    /**
     * The information line under the preview.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The text.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private String infoText() {
        DeltaPreview.Picture picture = preview == null ? null : preview.shown();

        if (picture == null) {
            return "";
        }

        String multiplier = MenuState.format(state.working("world").num("rivers.size_multiplier"), false);
        String end = !picture.passed() && !picture.draft() ? text("menu.text.preview_failed")
                : String.format(Locale.ROOT, text("menu.text.preview_done"), picture.attempt() + 1, picture.millis() / 1000.0);

        return String.format(Locale.ROOT, text("menu.text.preview_info"), String.format(Locale.ROOT, "%.0f", picture.riverWidth()),
                multiplier, picture.blocksWide(), end);
    }

    /**
     * Draw the open overlay list (preset menu or search results) above the widgets.
     *
     * Args:
     *     graphics
     *         Drawing target.
     *     mouseX
     *         Mouse x.
     *     mouseY
     *         Mouse y.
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
    private void drawOverlay(
            GuiGraphicsExtractor graphics,
            int mouseX,
            int mouseY
    ) {
        if (overlay.isEmpty()) {
            int y = layout.bodyTop() + 2;
            String none = String.format(Locale.ROOT, text("menu.text.no_results"), searchText);
            panel(graphics, layout.leftX() + 2, y, layout.leftX() + layout.leftWidth() - 2, y + font.lineHeight + 8);
            graphics.text(font, none, layout.leftX() + 8, y + 5, color("muted"), false);
            return;
        }

        Overlay first = overlay.get(0);
        Overlay last = overlay.get(overlay.size() - 1);
        panel(graphics, first.x(), first.y(), first.x() + first.width(), last.y() + last.height());

        for (Overlay line : overlay) {
            boolean over = mouseX >= line.x() && mouseX < line.x() + line.width()
                    && mouseY >= line.y() && mouseY < line.y() + line.height();

            if (over) {
                graphics.fill(line.x() + 1, line.y(), line.x() + line.width() - 1, line.y() + line.height(), color("row_hover"));
            }

            graphics.text(font, font.plainSubstrByWidth(line.first(), line.width() - 10), line.x() + 5, line.y() + 3, color("text"), false);

            if (!line.second().isEmpty()) {
                graphics.text(font, font.plainSubstrByWidth(line.second(), line.width() - 10), line.x() + 5,
                        line.y() + 4 + font.lineHeight, color("muted"), false);
            }
        }
    }

    /**
     * A panel background with an outline.
     *
     * Args:
     *     graphics
     *         Drawing target.
     *     left
     *         Left edge.
     *     top
     *         Top edge.
     *     right
     *         Right edge.
     *     bottom
     *         Bottom edge.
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
    private void panel(
            GuiGraphicsExtractor graphics,
            int left,
            int top,
            int right,
            int bottom
    ) {
        graphics.fill(left, top, right, bottom, color("panel"));
        graphics.outline(left, top, right - left, bottom - top, color("panel_line"));
    }

    // ------------------------------------------------------------------ settings helpers

    /**
     * A text from menu.properties.
     *
     * Args:
     *     key
     *         Key.
     *
     * Returns:
     *     The text.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When the key is missing.
     */
    private String text(
            String key
    ) {
        return menu.text(key);
    }

    /**
     * A whole number from menu.properties.
     *
     * Args:
     *     key
     *         Key.
     *
     * Returns:
     *     The number.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When the key is missing.
     */
    private int num(
            String key
    ) {
        return menu.integer(key);
    }

    /**
     * A screen colour (ui.color.<name> = #AARRGGBB).
     *
     * Args:
     *     name
     *         Colour name.
     *
     * Returns:
     *     ARGB colour.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     NumberFormatException
     *         When the colour is malformed.
     */
    private int color(
            String name
    ) {
        String hex = menu.text("ui.color." + name).trim().substring(1);

        return (int) Long.parseLong(hex, 16);
    }

    /**
     * The screen's height (helper so layout code reads like the other edges).
     *
     * Args:
     *     None
     *
     * Returns:
     *     Height in GUI units.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private int height() {
        return height;
    }
}

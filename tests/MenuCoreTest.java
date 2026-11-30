import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import net.lithodeltas.delta.DeltaSettings;
import net.lithodeltas.menu.FuzzySearch;
import net.lithodeltas.menu.MenuEntry;
import net.lithodeltas.menu.MenuSpec;
import net.lithodeltas.menu.MenuState;
import net.lithodeltas.world.DeltaPreview;

/**
 * Offline test of the settings screen's logic (no Minecraft needed): the settings list, the
 * search, the edit state (changes, reset, presets) and the preview's zoom and plain land.
 *
 * Usage:
 *     java MenuCoreTest <config folder>
 * Exit code 0 when every check passed.
 */
public final class MenuCoreTest {

    private static final List<Boolean> RESULTS = new ArrayList<>();

    /**
     * Run every check.
     *
     * Args:
     *     args
     *         The config folder (projects/lithodeltas/config).
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Prints the report; exits with 1 on failure.
     *
     * Raises:
     *     Exception
     *         When a file cannot be read.
     */
    public static void main(
            String[] args
    ) throws Exception {
        Path config = Path.of(args[0]);
        DeltaSettings menu = DeltaSettings.load(config.resolve("menu.properties"));
        DeltaSettings world = DeltaSettings.load(config.resolve("mouths.properties"));
        DeltaSettings lab = DeltaSettings.load(config.resolve("delta-lab.properties"));
        MenuSpec spec = MenuSpec.parse(menu);

        checkSpec(spec, world, lab, menu);
        checkSearch(spec, menu);
        checkState(spec, world, lab, config);
        checkPreview(world, lab, menu);

        long passed = RESULTS.stream().filter(ok -> ok).count();
        System.out.printf("%n%d of %d checks passed%n", passed, RESULTS.size());

        if (passed != RESULTS.size()) {
            System.exit(1);
        }
    }

    /**
     * The settings list: tabs, keys, defaults in range, texts present.
     *
     * Args:
     *     spec
     *         Parsed list.
     *     world
     *         World defaults.
     *     lab
     *         Lab defaults.
     *     menu
     *         menu.properties.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Reports results.
     *
     * Raises:
     *     None
     */
    private static void checkSpec(
            MenuSpec spec,
            DeltaSettings world,
            DeltaSettings lab,
            DeltaSettings menu
    ) {
        check("tabs as approved", spec.tabs().equals(List.of("River", "Delta", "Look", "Finding deltas")), spec.tabs().toString());

        List<String> problems = new ArrayList<>();

        for (MenuEntry entry : spec.entries()) {
            DeltaSettings file = entry.file().equals("lab") ? lab : entry.file().equals("world") ? world : null;

            if (file == null || !file.asMap().containsKey(entry.key())) {
                problems.add(entry.id() + " " + entry.key() + " not in " + entry.file());
                continue;
            }

            String value = file.text(entry.key()).trim();

            if (entry.isChoice() && !entry.options().contains(value)) {
                problems.add(entry.key() + " default " + value + " not an option");
            }

            if (!entry.isChoice()) {
                double number = Double.parseDouble(value);

                if (number < entry.min() || number > entry.max()) {
                    problems.add(entry.key() + " default " + number + " outside " + entry.min() + "-" + entry.max());
                }
            }

            if (entry.group().isEmpty() || entry.label().isEmpty() || entry.description().isEmpty()) {
                problems.add(entry.id() + " missing group, label or description");
            }
        }

        check("every setting exists, default in range", problems.isEmpty(), spec.entries().size() + " settings, problems: " + problems);

        List<String> split = new ArrayList<>();

        for (String tab : spec.tabs()) {
            List<String> seen = new ArrayList<>();
            String last = null;

            for (MenuEntry entry : spec.inTab(tab)) {
                if (!entry.group().equals(last)) {
                    if (seen.contains(entry.group())) {
                        split.add(tab + " > " + entry.group());
                    }

                    seen.add(entry.group());
                    last = entry.group();
                }
            }
        }

        check("each group appears once in its tab", split.isEmpty(), "split groups: " + split);

        List<String> missingTabText =spec.tabs().stream().filter(tab -> !menu.asMap().containsKey("menu.tab." + tab.replace(' ', '_'))).toList();
        check("every tab has a description", missingTabText.isEmpty(), "missing: " + missingTabText);
    }

    /**
     * The search box: typos still find the right settings; nonsense finds nothing.
     *
     * Args:
     *     spec
     *         Parsed list.
     *     menu
     *         menu.properties.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Reports results.
     *
     * Raises:
     *     None
     */
    private static void checkSearch(
            MenuSpec spec,
            DeltaSettings menu
    ) {
        FuzzySearch search = new FuzzySearch(menu);

        check("distance: one swap counts 1", FuzzySearch.distance("widht", "width") == 1, "widht -> width");
        check("distance: one missing letter counts 1", FuzzySearch.distance("marh", "marsh") == 1, "marh -> marsh");

        expectTop(search, spec, "widht", List.of("mouths.min_river_width", "mouths.max_river_width"));
        expectTop(search, spec, "marhs", List.of("marsh.amount"));
        expectTop(search, spec, "delta size", List.of("delta.size_multiplier"));
        expectTop(search, spec, "tres", List.of("world.tree_density"));
        expectTop(search, spec, "colour", List.of("paint.water_biome"));

        List<FuzzySearch.Hit> none = search.find("xyzzy", spec.entries());
        check("search: nonsense finds nothing", none.isEmpty(), "found " + none.size());
        check("search: blank finds nothing", search.find("   ", spec.entries()).isEmpty(), "blank query");
    }

    /**
     * Check that the first hits of a query include the expected keys.
     *
     * Args:
     *     search
     *         The search.
     *     spec
     *         Parsed list.
     *     query
     *         Typed text.
     *     expected
     *         Keys that must be among the first hits (as many hits as keys).
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Reports one result.
     *
     * Raises:
     *     None
     */
    private static void expectTop(
            FuzzySearch search,
            MenuSpec spec,
            String query,
            List<String> expected
    ) {
        List<FuzzySearch.Hit> hits = search.find(query, spec.entries());
        List<String> top = hits.stream().limit(expected.size()).map(hit -> hit.entry().key()).toList();
        boolean ok = top.containsAll(expected);

        check("search \"" + query + "\"", ok, "first hits " + hits.stream().map(h -> h.entry().label()).limit(4).toList());
    }

    /**
     * The edit state: change, clamp, reset one, reset all, presets.
     *
     * Args:
     *     spec
     *         Parsed list.
     *     world
     *         World defaults (used as saved and defaults).
     *     lab
     *         Lab defaults.
     *     config
     *         Config folder (for a bundled preset).
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Reports results.
     *
     * Raises:
     *     Exception
     *         When the preset cannot be read.
     */
    private static void checkState(
            MenuSpec spec,
            DeltaSettings world,
            DeltaSettings lab,
            Path config
    ) throws Exception {
        MenuState state = new MenuState(spec, world, lab, world, lab);
        MenuEntry river = spec.find("world", "rivers.size_multiplier");
        MenuEntry survey = spec.find("world", "survey.default_distance");
        MenuEntry water = spec.find("world", "paint.water_biome");

        check("fresh state has no changes", state.changeCount() == 0, state.changeCount() + " changes");

        double kept = state.setNumber(river, 9);
        check("values kept within range", kept == river.max(), "set 9, kept " + kept);

        state.setNumber(survey, 12345.6);
        check("whole numbers for int settings", state.text(survey).equals("12346"), state.text(survey));

        state.setChoice(water, "land");
        Map<String, Map<String, String>> changes = state.changes();
        check("changes list what differs", state.changeCount() == 3 && changes.get("world").containsKey("rivers.size_multiplier"),
                changes.toString());
        check("working settings feed the preview", state.working("world").num("rivers.size_multiplier") == river.max(),
                "rivers.size_multiplier " + state.working("world").text("rivers.size_multiplier"));

        state.resetToDefault(river);
        check("reset one setting", !state.isChanged(river) && state.isDefault(river), state.text(river));

        state.resetAll();
        check("reset all", state.changeCount() == 0, state.changeCount() + " changes left");

        DeltaSettings preset = DeltaSettings.load(config.resolve("presets").resolve("big-and-extensive.properties"));
        int applied = state.applyPreset(preset.asMap());
        boolean labChanged = !state.changes().get("lab").isEmpty();
        check("preset applies (screen and lab keys)", applied > 0 && labChanged,
                applied + " values applied, " + state.changeCount() + " changes");
    }

    /**
     * The preview: zoom on the delta differs from the whole plan; plain land removes plant
     * dots from the original land.
     *
     * Args:
     *     world
     *         World settings.
     *     lab
     *         Lab settings.
     *     menu
     *         menu.properties (preview.* keys).
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Reports results.
     *
     * Raises:
     *     None
     */
    private static void checkPreview(
            DeltaSettings world,
            DeltaSettings lab,
            DeltaSettings menu
    ) {
        DeltaSettings small = world.withOverrides(Map.of("rivers.size_multiplier", "1"));
        DeltaPreview.Picture zoomed = DeltaPreview.render(lab, small, menu.withOverrides(Map.of("preview.zoom", "delta")));
        DeltaPreview.Picture whole = DeltaPreview.render(lab, small, menu.withOverrides(Map.of("preview.zoom", "whole")));
        check("zoom on the delta differs from the whole plan", !java.util.Arrays.equals(zoomed.argb(), whole.argb()), "same seed, two framings");

        int flower = 0xFF000000 | Integer.parseInt(menu.text("preview.color.flower").substring(1), 16);
        DeltaSettings busy = menu.withOverrides(Map.of("preview.zoom", "whole", "preview.plain_land", "false"));
        long plainDots = java.util.Arrays.stream(whole.argb()).filter(p -> p == flower).count();
        long busyDots = java.util.Arrays.stream(DeltaPreview.render(lab, small, busy).argb()).filter(p -> p == flower).count();
        check("plain land drops flower dots on the original land", plainDots < busyDots,
                "flower pixels plain " + plainDots + " vs not plain " + busyDots);
    }

    /**
     * Record and print one check.
     *
     * Args:
     *     name
     *         Check name.
     *     ok
     *         Whether it passed.
     *     detail
     *         What was found.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Prints a line; remembers the result.
     *
     * Raises:
     *     None
     */
    private static void check(
            String name,
            boolean ok,
            String detail
    ) {
        RESULTS.add(ok);
        System.out.println("[" + (ok ? "PASS" : "FAIL") + "] " + name + ": " + detail);
    }
}

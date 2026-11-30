package net.lithodeltas.menu;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import net.lithodeltas.delta.DeltaSettings;

/**
 * The settings screen's search: one box that searches every tab, forgiving typos.
 *
 * A setting matches when every typed word matches one of the setting's words (its label,
 * group, tab, description and extra search words). A typed word matches a setting word when
 * it is equal (3 points), the start of it with 3+ letters (2 points), or within a few letter
 * changes by the Damerau-Levenshtein distance (1 point): insert, delete, replace, or swap two
 * neighbouring letters each count 1. Label words count double. Best total first.
 * Limits come from the search.* keys of menu.properties.
 */
public final class FuzzySearch {

    private static final int EXACT = 3;
    private static final int PREFIX = 2;
    private static final int FUZZY = 1;
    private static final int PREFIX_MIN = 3;

    private final int fuzzyMinLength;
    private final int maxDistanceShort;
    private final int longWordLength;
    private final int maxDistanceLong;
    private final int maxResults;

    /**
     * One search hit.
     *
     * Args:
     *     entry
     *         The matching setting.
     *     score
     *         Higher is better.
     */
    public record Hit(
            MenuEntry entry,
            double score
    ) {
    }

    /**
     * Create a search with the limits from menu.properties.
     *
     * Args:
     *     menu
     *         The menu.properties settings.
     *
     * Returns:
     *     A new search.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When a search.* key is missing.
     */
    public FuzzySearch(
            DeltaSettings menu
    ) {
        this.fuzzyMinLength = menu.integer("search.fuzzy_min_length");
        this.maxDistanceShort = menu.integer("search.max_distance_short");
        this.longWordLength = menu.integer("search.long_word_length");
        this.maxDistanceLong = menu.integer("search.max_distance_long");
        this.maxResults = menu.integer("search.max_results");
    }

    /**
     * Find the settings matching a typed text, best first.
     *
     * Args:
     *     query
     *         What the player typed.
     *     entries
     *         The settings to search.
     *
     * Returns:
     *     Up to search.max_results hits (empty for a blank query).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public List<Hit> find(
            String query,
            List<MenuEntry> entries
    ) {
        List<String> typed = words(query);
        List<Hit> hits = new ArrayList<>();

        if (typed.isEmpty()) {
            return hits;
        }

        for (MenuEntry entry : entries) {
            double score = score(typed, entry);

            if (score > 0) {
                hits.add(new Hit(entry, score));
            }
        }

        hits.sort(Comparator.comparingDouble(Hit::score).reversed());

        return hits.subList(0, Math.min(maxResults, hits.size()));
    }

    /**
     * Score one setting against the typed words (0 when any typed word has no match).
     *
     * Args:
     *     typed
     *         Typed words, lower case.
     *     entry
     *         The setting.
     *
     * Returns:
     *     The score.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private double score(
            List<String> typed,
            MenuEntry entry
    ) {
        Set<String> label = new LinkedHashSet<>(words(entry.label()));
        Set<String> other = new LinkedHashSet<>();

        other.addAll(words(entry.group()));
        other.addAll(words(entry.tab()));
        other.addAll(words(entry.description()));

        for (String extra : entry.searchWords()) {
            other.addAll(words(extra));
        }

        double total = 0;

        for (String word : typed) {
            double inLabel = 2.0 * best(word, label);
            double elsewhere = best(word, other);
            double score = Math.max(inLabel, elsewhere);

            if (score == 0) {
                return 0;
            }

            total += score;
        }

        return total;
    }

    /**
     * The best match of a typed word among a setting's words.
     *
     * Args:
     *     typed
     *         One typed word.
     *     candidates
     *         The setting's words.
     *
     * Returns:
     *     3 equal, 2 prefix, 1 close enough, 0 none.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    int best(
            String typed,
            Set<String> candidates
    ) {
        int best = 0;

        for (String word : candidates) {
            if (word.equals(typed)) {
                return EXACT;
            }

            if (typed.length() >= PREFIX_MIN && word.startsWith(typed)) {
                best = Math.max(best, PREFIX);
            } else if (close(typed, word)) {
                best = Math.max(best, FUZZY);
            }
        }

        return best;
    }

    /**
     * Whether two words are within the allowed number of letter changes.
     *
     * Args:
     *     typed
     *         Typed word.
     *     word
     *         Setting word.
     *
     * Returns:
     *     True when close enough.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    boolean close(
            String typed,
            String word
    ) {
        if (typed.length() < fuzzyMinLength) {
            return false;
        }

        int allowed = typed.length() >= longWordLength ? maxDistanceLong : maxDistanceShort;

        if (Math.abs(typed.length() - word.length()) > allowed) {
            return false;
        }

        return distance(typed, word) <= allowed;
    }

    /**
     * Damerau-Levenshtein distance (optimal string alignment): the fewest single-letter
     * inserts, deletes, replacements and swaps of two neighbouring letters that turn a into b.
     *
     * Args:
     *     a
     *         First word.
     *     b
     *         Second word.
     *
     * Returns:
     *     The distance.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public static int distance(
            String a,
            String b
    ) {
        int[][] d = new int[a.length() + 1][b.length() + 1];

        for (int i = 0; i <= a.length(); i++) {
            d[i][0] = i;
        }

        for (int j = 0; j <= b.length(); j++) {
            d[0][j] = j;
        }

        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                int delete = d[i - 1][j] + 1;
                int insert = d[i][j - 1] + 1;
                int replace = d[i - 1][j - 1] + cost;
                d[i][j] = Math.min(delete, Math.min(insert, replace));

                boolean swapped = i > 1 && j > 1
                        && a.charAt(i - 1) == b.charAt(j - 2)
                        && a.charAt(i - 2) == b.charAt(j - 1);

                if (swapped) {
                    d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
                }
            }
        }

        return d[a.length()][b.length()];
    }

    /**
     * Split a text into lower-case words (letters and digits).
     *
     * Args:
     *     text
     *         Any text.
     *
     * Returns:
     *     The words, in order.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    static List<String> words(
            String text
    ) {
        List<String> out = new ArrayList<>();

        for (String part : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (!part.isEmpty()) {
                out.add(part);
            }
        }

        return out;
    }
}

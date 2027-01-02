package dev.voidcraft.bootstrap.scenario;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;

/**
 * The scenario names closest to one typed that is none, and the exact line that starts each (the owner, 2027-01-02:
 * {@code scenario bringintractor} was refused with no hint that {@code scenario tractor bringin} is the film).
 *
 * <p>Case, hyphens and the word {@code tractor} are ignored, so {@code bringintractor}, {@code tractorbringin} and
 * {@code bring-in} all read as {@code bringin}. A name is close when it is the same, when one holds the other (both at
 * least three letters), or when it is a few letters' edit away.
 */
final class ScenarioNames {

    /** The most names a refusal offers. */
    static final int MAX_SUGGESTIONS = 3;

    private static final String TRACTOR = "tractor";
    private static final String WATCH = "-watch";
    private static final int MIN_CONTAINED = 3;

    private ScenarioNames() {
    }

    /**
     * @param typed what the player typed after {@code scenario}
     * @param ids every scenario's name, in the registry's order
     * @return up to {@link #MAX_SUGGESTIONS} names, the closest first; empty when none is near
     */
    static List<String> closest(String typed, List<String> ids) {
        String wanted = normalized(typed);
        record Scored(String id, int score, int order) {
        }
        List<Scored> near = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            OptionalInt score = score(wanted, normalized(ids.get(i)));
            if (score.isPresent()) {
                near.add(new Scored(ids.get(i), score.getAsInt(), i));
            }
        }
        return near.stream().sorted(Comparator.comparingInt(Scored::score).thenComparingInt(Scored::order))
                .limit(MAX_SUGGESTIONS).map(Scored::id).toList();
    }

    /**
     * @param id a scenario's name
     * @return the command that starts it: a tractor film under {@code scenario tractor}, a watcher's half with
     *     {@code watch} after its scenario's name
     */
    static String line(String id) {
        boolean watch = id.endsWith(WATCH);
        String base = watch ? id.substring(0, id.length() - WATCH.length()) : id;
        boolean film = java.util.Arrays.stream(TractorFilmScenario.Film.values())
                .anyMatch(each -> each.id().equals(base));
        return "/voidcraftdev scenario " + (film ? TRACTOR + " " : "") + base + (watch ? " watch" : "");
    }

    private static OptionalInt score(String wanted, String id) {
        if (wanted.equals(id)) {
            return OptionalInt.of(0);
        }
        int shorter = Math.min(wanted.length(), id.length());
        if (shorter >= MIN_CONTAINED && (id.contains(wanted) || wanted.contains(id))) {
            return OptionalInt.of(Math.abs(id.length() - wanted.length()));
        }
        int edits = edits(wanted, id);
        return edits <= Math.max(1, wanted.length() / 3) ? OptionalInt.of(edits) : OptionalInt.empty();
    }

    private static String normalized(String name) {
        String letters = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        String withoutTractor = letters.replace(TRACTOR, "");
        return withoutTractor.isEmpty() ? letters : withoutTractor;
    }

    /** Levenshtein distance. */
    private static int edits(String a, String b) {
        int[] previous = new int[b.length() + 1];
        int[] current = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int substitute = previous[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1);
                current[j] = Math.min(substitute, Math.min(previous[j], current[j - 1]) + 1);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.length()];
    }
}

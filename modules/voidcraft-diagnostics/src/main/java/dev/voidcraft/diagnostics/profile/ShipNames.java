package dev.voidcraft.diagnostics.profile;

import dev.voidcraft.contract.profile.TickOverview;
import dev.voidcraft.model.ship.ShipHandle;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The names one frame shows: each ship in it asked for once, made readable, and made distinct. Built per published
 * frame, never per tick.
 */
final class ShipNames {
    private static final Pattern RUN = Pattern.compile("^(spawn|match|hangar|collision)-[0-9]+(-|$)");
    private static final Pattern SCENARIO = Pattern.compile("^scenario-[0-9]+-");
    private static final Pattern VESSEL = Pattern.compile("^vessel-(.+?)-r[0-9]+-[0-9a-f]{8}$");
    private static final Set<String> CAPITALS = Set.of("uss", "iss", "hms", "ss", "ncc");
    private final ShipLabels source;
    private Collection<String> scenarios;
    private final Map<Integer, String> raw = new LinkedHashMap<>();
    private Map<Integer, String> shown;

    ShipNames(ShipLabels source) {
        this.source = source;
    }

    void add(ShipHandle ship, int alias) {
        if (!raw.containsKey(alias)) {
            String name;
            try {
                if (scenarios == null) {
                    scenarios = source.scenarios();
                }
                name = readable(source.slug(ship), scenarios);
            } catch (RuntimeException unavailable) {
                name = "";
            }
            raw.put(alias, name);
            shown = null;
        }
    }

    /** @return the ship's name as sent, empty when she has none */
    String of(int alias) {
        if (shown == null) {
            shown = distinct(raw);
        }
        return shown.getOrDefault(alias, "");
    }

    /** Ships that read the same get their alias after the name: {@code Strake 2}, {@code Strake 5}. */
    static Map<Integer, String> distinct(Map<Integer, String> names) {
        var count = new HashMap<String, Integer>();
        names.values().forEach(name -> {
            if (!name.isEmpty()) {
                count.merge(name.toLowerCase(Locale.ROOT), 1, Integer::sum);
            }
        });
        var out = new HashMap<Integer, String>();
        names.entrySet().stream().sorted(Comparator.comparingInt(Map.Entry::getKey)).forEach(e -> {
            String name = e.getValue();
            if (!name.isEmpty() && count.get(name.toLowerCase(Locale.ROOT)) > 1) {
                String suffix = " " + e.getKey();
                name = TickOverview.cleanName(cut(name, TickOverview.NAME_BYTES - suffix.length()) + suffix);
            }
            out.put(e.getKey(), name);
        });
        return out;
    }

    private static String cut(String name, int bytes) {
        var out = new StringBuilder();
        int used = 0;
        for (int i = 0; i < name.length(); ) {
            int c = name.codePointAt(i);
            i += Character.charCount(c);
            int size = new String(Character.toChars(c)).getBytes(StandardCharsets.UTF_8).length;
            if (used + size > bytes) {
                break;
            }
            used += size;
            out.appendCodePoint(c);
        }
        return out.toString().strip();
    }

    /**
     * An engine label made readable. Voidcraft's own builds name ships {@code voidcraft-<scope>-<key>}, where the
     * scope is {@code spawn-3}, {@code match-2}, {@code hangar-1} or {@code scenario-4-<scenario id>}; vessels from
     * space content are {@code vessel-<path>-r<revision>-<hash>}. Those parts are dropped, dashes become spaces and
     * words are capitalised, {@code uss} as {@code USS}. Any other label (a player's own ship) is only tidied.
     *
     * @param slug the engine's label, or null
     * @param scenarios every scenario id, so that one with a dash in it is dropped whole
     * @return the name, empty when there is none
     */
    static String readable(String slug, Collection<String> scenarios) {
        if (slug == null) {
            return "";
        }
        String s = slug.strip().toLowerCase(Locale.ROOT);
        var vessel = VESSEL.matcher(s);
        if (vessel.matches()) {
            s = vessel.group(1);
        } else if (s.startsWith("voidcraft-")) {
            s = s.substring("voidcraft-".length());
            var run = RUN.matcher(s);
            var scenario = SCENARIO.matcher(s);
            if (run.find()) {
                String rest = s.substring(run.end());
                s = rest.isEmpty() ? s : rest;
            } else if (scenario.find()) {
                String rest = s.substring(scenario.end());
                String id = scenarios.stream().filter(known -> rest.startsWith(known + "-"))
                        .max(Comparator.comparingInt(String::length)).orElse(null);
                s = id == null ? rest : rest.substring(id.length() + 1);
            }
        }
        return TickOverview.cleanName(words(s));
    }

    static String words(String slug) {
        var out = new StringBuilder();
        for (String word : slug.split("[-_\\s]+")) {
            if (word.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            String lower = word.toLowerCase(Locale.ROOT);
            if (CAPITALS.contains(lower)) {
                out.append(lower.toUpperCase(Locale.ROOT));
            } else {
                out.appendCodePoint(Character.toUpperCase(lower.codePointAt(0)))
                        .append(lower.substring(Character.charCount(lower.codePointAt(0))));
            }
        }
        return out.toString();
    }
}

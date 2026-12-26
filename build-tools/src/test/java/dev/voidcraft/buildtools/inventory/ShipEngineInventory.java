package dev.voidcraft.buildtools.inventory;

import dev.voidcraft.buildtools.smoke.Json;
import dev.voidcraft.verification.issue2.boundary.SourceUnit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Compares the ship engine inventories under {@code docs/ship-engine-inventory/} with the source tree (ADR-0183).
 *
 * <p>The lists decide what happens to a file when Valkyrien Skies goes, so a file nobody listed is a file nobody
 * decided about. This reads the tree rather than trusting the lists: every mixin a Voidcraft config names and every
 * production collision source needs a row, and a row that names something no longer there is reported too.</p>
 */
final class ShipEngineInventory {

    private static final String FOLDER = "docs/ship-engine-inventory/";
    /** A kept mixin of ours needs a phase only when the change of engine touches it. */
    private static final Table MIXINS = new Table("voidcraft-mixins.tsv",
            List.of("mixin", "side", "target", "because_of_vs", "decision", "phase", "reason"),
            List.of("keep", "drop"), Map.of("because_of_vs", List.of("yes", "partly", "no")),
            List.of("-", "3", "4", "6"));
    /** A kept Valkyrien Skies patch always needs a phase: that is when our own version of it has to work. */
    private static final Table PATCHES = new Table("vs-patches.tsv",
            List.of("mixin", "side", "target", "decision", "phase", "reason"),
            List.of("keep", "drop"), Map.of("side", List.of("both", "client")), List.of("3", "4", "6"));
    private static final Table SOURCES = new Table("collision-sources.tsv",
            List.of("file", "develop_lines", "pr996_lines", "role", "decision", "reason"),
            List.of("keep", "rework", "scrap"), Map.of("role", List.of("crash", "uses", "other")), List.of());

    /** A source outside the crash packages belongs in the list as soon as it uses one of their types. */
    private static final Pattern CRASH_TYPE =
            Pattern.compile("dev\\.voidcraft\\.(?:(?:.*\\.)?collision|adapter\\.vs\\.contact)(?:\\..*)?");

    private ShipEngineInventory() {
    }

    /** Every disagreement between the inventories and the tree below {@code repository}, one line each, sorted. */
    static List<String> problems(Path repository) throws IOException {
        List<String> problems = new ArrayList<>();
        var mixins = MIXINS.read(repository, problems);
        if (mixins != null) {
            Map<String, String> configured = configuredMixins(repository);
            missing(MIXINS, configured.keySet(), mixins, problems);
            for (var row : mixins.entrySet()) {
                String applied = configured.get(row.getKey());
                String listed = row.getValue().get(1);
                if (applied == null) {
                    problems.add(MIXINS.name + ": " + row.getKey() + " is in no mixin config");
                } else if (!applied.equals(listed)) {
                    problems.add(MIXINS.name + ": " + row.getKey() + " is listed as '" + listed
                            + "', but its config applies it as '" + applied + "'");
                }
            }
        }
        var sources = SOURCES.read(repository, problems);
        if (sources != null) {
            missing(SOURCES, collisionSources(repository), sources, problems);
            for (var row : sources.entrySet()) {
                // "-" marks a file only the crash pull request has, so this tree is right not to have it.
                boolean expected = !row.getValue().get(1).equals("-");
                boolean present = Files.isRegularFile(repository.resolve(row.getKey()));
                if (expected && !present) {
                    problems.add(SOURCES.name + ": " + row.getKey() + " is not in the tree");
                } else if (present && !expected) {
                    problems.add(SOURCES.name + ": " + row.getKey()
                            + " is in the tree, so its develop_lines cannot be '-'");
                }
            }
        }
        PATCHES.read(repository, problems);
        problems.sort(null);
        return List.copyOf(problems);
    }

    private static void missing(Table table, Set<String> found, Map<String, List<String>> rows, List<String> problems) {
        for (String key : found) {
            if (!rows.containsKey(key)) {
                problems.add(table.name + ": no row for " + key);
            }
        }
    }

    /** Every mixin our configs name, with the side its config applies it on. */
    private static Map<String, String> configuredMixins(Path repository) throws IOException {
        Map<String, String> sides = new TreeMap<>();
        for (String path : files(repository, "src/main/resources", ".mixins.json")) {
            Map<String, Object> config = Json.parseObject(Files.readString(repository.resolve(path)));
            for (String list : List.of("mixins", "client", "server")) {
                String side = list.equals("mixins") ? "both" : list;
                if (config.get(list) instanceof List<?> listed) {
                    listed.forEach(name -> sides.merge(config.get("package") + "." + name, side,
                            (one, other) -> one.equals(other) ? one : "both"));
                }
            }
        }
        return sides;
    }

    private static Set<String> collisionSources(Path repository) throws IOException {
        Set<String> found = new TreeSet<>();
        for (String path : files(repository, "src/main/java", ".java")) {
            String name = path.substring(path.lastIndexOf('/') + 1);
            if (path.contains("/collision/") || path.contains("/adapter/vs/contact/") || name.contains("Collision")
                    || usesACrashType(repository.resolve(path), path)) {
                found.add(path);
            }
        }
        return found;
    }

    /** By import or by its full name in the code. A comment or a string that only mentions the type does not count. */
    private static boolean usesACrashType(Path file, String path) throws IOException {
        return SourceUnit.read(file, path, Set.of("dev")).references().stream()
                .anyMatch(reference -> reference.origin() != SourceUnit.Origin.STRING_LITERAL
                        && CRASH_TYPE.matcher(reference.symbol()).matches());
    }

    /** Files below {@code modules/<module>/<root>}, as {@code /}-separated paths on every operating system. */
    private static List<String> files(Path repository, String root, String suffix) throws IOException {
        List<String> found = new ArrayList<>();
        try (Stream<Path> modules = Files.list(repository.resolve("modules"))) {
            for (Path folder : modules.map(module -> module.resolve(root)).filter(Files::isDirectory).toList()) {
                try (Stream<Path> walk = Files.walk(folder)) {
                    walk.filter(Files::isRegularFile).map(file -> repository.relativize(file).toString()
                            .replace('\\', '/')).filter(path -> path.endsWith(suffix)).forEach(found::add);
                }
            }
        }
        return found;
    }

    /**
     * One tab-separated list: a header line, then one row per item whose first column names it.
     *
     * @param words the only words a column may hold, for the columns that have such a set
     * @param keptPhases the phases a kept row may name; a dropped row always says "-"
     */
    private record Table(String name, List<String> columns, List<String> decisions, Map<String, List<String>> words,
                         List<String> keptPhases) {

        /** The rows by name, or null when the header is wrong and no row can be trusted. */
        Map<String, List<String>> read(Path repository, List<String> problems) throws IOException {
            List<String> lines = Files.readAllLines(repository.resolve(FOLDER + name));
            if (lines.isEmpty() || !List.of(lines.get(0).split("\t", -1)).equals(columns)) {
                problems.add(name + ": the first line must be " + columns);
                return null;
            }
            Map<String, List<String>> rows = new LinkedHashMap<>();
            for (int i = 1; i < lines.size(); i++) {
                List<String> row = List.of(lines.get(i).split("\t", -1));
                String where = name + ": line " + (i + 1);
                if (row.size() != columns.size()) {
                    problems.add(where + " has " + row.size() + " columns, not " + columns.size());
                    continue;
                }
                String decision = row.get(columns.indexOf("decision"));
                if (!decisions.contains(decision)) {
                    problems.add(where + " decides '" + decision + "', which is none of " + decisions);
                }
                words.forEach((column, allowed) -> refuse(where, column, row, allowed, problems));
                if (columns.contains("phase")) {
                    refuse(where, "phase", row, decision.equals("drop") ? List.of("-") : keptPhases, problems);
                }
                if (row.get(columns.indexOf("reason")).isBlank()) {
                    problems.add(where + " gives no reason");
                }
                if (rows.putIfAbsent(row.get(0), row) != null) {
                    problems.add(where + " repeats " + row.get(0));
                }
            }
            return rows;
        }

        private void refuse(String where, String column, List<String> row, List<String> allowed,
                            List<String> problems) {
            String word = row.get(columns.indexOf(column));
            if (!allowed.contains(word)) {
                problems.add(where + " has " + column + " '" + word + "', which is none of " + allowed);
            }
        }
    }
}

package dev.voidcraft.buildtools.inventory;

import dev.voidcraft.buildtools.smoke.Json;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    private static final Table MIXINS = new Table("voidcraft-mixins.tsv",
            List.of("mixin", "side", "target", "because_of_vs", "decision", "phase", "reason"),
            List.of("keep", "drop"));
    private static final Table PATCHES = new Table("vs-patches.tsv",
            List.of("mixin", "side", "target", "decision", "phase", "reason"), List.of("keep", "drop"));
    private static final Table SOURCES = new Table("collision-sources.tsv",
            List.of("file", "develop_lines", "pr996_lines", "role", "decision", "reason"),
            List.of("keep", "rework", "scrap"));

    /** A source outside the collision packages belongs in the list as soon as it uses one of their types. */
    private static final Pattern COLLISION_IMPORT =
            Pattern.compile("^import (static )?dev\\.voidcraft\\.[\\w.]*\\bcollision\\.", Pattern.MULTILINE);

    private ShipEngineInventory() {
    }

    /** Every disagreement between the inventories and the tree below {@code repository}, one line each, sorted. */
    static List<String> problems(Path repository) throws IOException {
        List<String> problems = new ArrayList<>();
        var mixins = MIXINS.read(repository, problems);
        if (mixins != null) {
            Set<String> configured = configuredMixins(repository);
            missing(MIXINS, configured, mixins, problems);
            for (String listed : mixins.keySet()) {
                if (!configured.contains(listed)) {
                    problems.add(MIXINS.name + ": " + listed + " is in no mixin config");
                }
            }
        }
        var sources = SOURCES.read(repository, problems);
        if (sources != null) {
            missing(SOURCES, collisionSources(repository), sources, problems);
            for (var row : sources.entrySet()) {
                // "-" marks a file only the crash pull request has, so this tree is right not to have it.
                boolean expected = !row.getValue().get(1).equals("-");
                if (expected && !Files.isRegularFile(repository.resolve(row.getKey()))) {
                    problems.add(SOURCES.name + ": " + row.getKey() + " is not in the tree");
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

    private static Set<String> configuredMixins(Path repository) throws IOException {
        Set<String> names = new TreeSet<>();
        for (String path : files(repository, "src/main/resources", ".mixins.json")) {
            Map<String, Object> config = Json.parseObject(Files.readString(repository.resolve(path)));
            for (String side : List.of("mixins", "client", "server")) {
                if (config.get(side) instanceof List<?> listed) {
                    listed.forEach(name -> names.add(config.get("package") + "." + name));
                }
            }
        }
        return names;
    }

    private static Set<String> collisionSources(Path repository) throws IOException {
        Set<String> found = new TreeSet<>();
        for (String path : files(repository, "src/main/java", ".java")) {
            String name = path.substring(path.lastIndexOf('/') + 1);
            if (path.contains("/collision/") || path.contains("/adapter/vs/contact/") || name.contains("Collision")
                    || COLLISION_IMPORT.matcher(Files.readString(repository.resolve(path))).find()) {
                found.add(path);
            }
        }
        return found;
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

    /** One tab-separated list: a header line, then one row per item whose first column names it. */
    private record Table(String name, List<String> columns, List<String> decisions) {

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
                if (row.get(columns.indexOf("reason")).isBlank()) {
                    problems.add(where + " gives no reason");
                }
                if (rows.putIfAbsent(row.get(0), row) != null) {
                    problems.add(where + " repeats " + row.get(0));
                }
            }
            return rows;
        }
    }
}

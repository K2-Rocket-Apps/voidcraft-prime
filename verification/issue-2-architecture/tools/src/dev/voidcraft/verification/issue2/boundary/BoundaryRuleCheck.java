package dev.voidcraft.verification.issue2.boundary;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Executable prototype of the ADR-0002 dependency rule.
 *
 * <p>Given the approved module rules and a source tree it reports every module
 * dependency violation, forbidden external package reference, undeclared
 * external dependency, and misplaced package declaration. With {@code --expect}
 * it additionally fails when the detected set differs from a hand-authored
 * expectation, which is how the negative fixtures prove the checker actually
 * detects rather than silently passing.</p>
 *
 * <p>The tool depends on the JDK only. It reads files, writes one report, and
 * returns an exit code, so it can be wired into a Gradle verification task with
 * declared inputs and outputs without adding a build dependency.</p>
 */
public final class BoundaryRuleCheck {

    /** Pictures, sounds and meshes. Every other file among a module's resources is read, whatever its ending. */
    private static final Set<String> BINARY_ENDINGS = Set.of(".png", ".ogg", ".vmesh");

    public record Violation(String relativePath, int line, String code, String module, String symbol, String origin) {

        String render() {
            return relativePath + ":" + line + ": " + code
                    + " module=" + module
                    + " ref=" + symbol
                    + " origin=" + origin;
        }
    }

    private BoundaryRuleCheck() {
    }

    public static void main(String[] args) {
        try {
            System.exit(run(args));
        } catch (IllegalArgumentException usage) {
            System.err.println("boundary-rule-check: " + usage.getMessage());
            System.exit(2);
        } catch (IOException failure) {
            System.err.println("boundary-rule-check: I/O failure: " + failure);
            System.exit(2);
        }
    }

    private static int run(String[] args) throws IOException {
        Map<String, String> options = parseOptions(args);

        if (options.containsKey("generate")) {
            int files = Integer.parseInt(require(options, "count"));
            generateSyntheticTree(Path.of(options.get("generate")), files);
            System.out.println("generated " + files + " synthetic source files under " + options.get("generate"));
            return 0;
        }

        Path rulesFile = Path.of(require(options, "rules"));
        Path root = Path.of(require(options, "root"));
        String label = options.getOrDefault("label", root.getFileName().toString());

        ModuleRules rules = ModuleRules.parse(rulesFile);

        long startNanos = System.nanoTime();
        List<SourceUnit> units = collectSources(root, rules.referenceRoots());
        List<Violation> violations = new ArrayList<>(analyse(rules, units));
        List<Path> resources = collectResources(root);
        violations.addAll(analyseResources(rules, root, resources));
        long elapsedNanos = System.nanoTime() - startNanos;

        violations.sort(Comparator.comparing(Violation::relativePath)
                .thenComparingInt(Violation::line)
                .thenComparing(Violation::code)
                .thenComparing(Violation::symbol)
                .thenComparing(Violation::origin));

        int totalLines = units.stream().mapToInt(SourceUnit::lineCount).sum();
        int totalReferences = units.stream().mapToInt(unit -> unit.references().size()).sum();

        List<String> report = new ArrayList<>();
        report.add("# boundary-rule-check report");
        report.add("label: " + label);
        report.add("rules: " + rulesFile);
        report.add("root: " + root);
        report.add("modules: " + rules.modules().size());
        report.add("sourceFiles: " + units.size());
        report.add("resourceFiles: " + resources.size());
        report.add("sourceLines: " + totalLines);
        report.add("references: " + totalReferences);
        report.add("violations: " + violations.size());
        report.add("elapsedMillis: " + (elapsedNanos / 1_000_000));
        report.add("");
        for (Violation violation : violations) {
            report.add(violation.render());
        }
        while (!report.isEmpty() && report.get(report.size() - 1).isEmpty()) {
            report.remove(report.size() - 1);
        }

        String rendered = String.join(System.lineSeparator(), report) + System.lineSeparator();
        System.out.print(rendered);
        if (options.containsKey("report")) {
            Path reportPath = Path.of(options.get("report"));
            if (reportPath.getParent() != null) {
                Files.createDirectories(reportPath.getParent());
            }
            Files.writeString(reportPath, rendered, StandardCharsets.UTF_8);
        }

        List<String> actual = violations.stream().map(Violation::render).toList();
        if (options.containsKey("expect")) {
            List<String> expected = Files.readAllLines(Path.of(options.get("expect")), StandardCharsets.UTF_8)
                    .stream()
                    .map(String::trim)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .sorted()
                    .toList();
            List<String> sortedActual = actual.stream().sorted().toList();
            List<String> missing = expected.stream().filter(line -> !sortedActual.contains(line)).toList();
            List<String> unexpected = sortedActual.stream().filter(line -> !expected.contains(line)).toList();
            if (missing.isEmpty() && unexpected.isEmpty()) {
                System.out.println("EXPECTATION MATCH: " + expected.size() + " seeded violations detected exactly.");
                return 0;
            }
            missing.forEach(line -> System.out.println("MISSING (seeded but not detected): " + line));
            unexpected.forEach(line -> System.out.println("UNEXPECTED (detected but not seeded): " + line));
            return 1;
        }

        if (violations.isEmpty()) {
            System.out.println("CLEAN: no module boundary violations.");
            return 0;
        }
        return 1;
    }

    static List<SourceUnit> collectSources(Path root, Set<String> referenceRoots) throws IOException {
        List<SourceUnit> units = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            List<Path> files = walk.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString();
                        return name.endsWith(".java") || name.endsWith(".kt");
                    })
                    .sorted()
                    .toList();
            for (Path file : files) {
                String relative = root.relativize(file).toString().replace('\\', '/');
                units.add(SourceUnit.read(file, relative, referenceRoots));
            }
        }
        return units;
    }

    /**
     * Non-source files that can name a class: everything a module ships as a
     * resource, and mod metadata, mixin configs, service declarations, and build
     * scripts wherever they are. A `fabric.mod.json` entrypoint or a mixin target
     * is a real reference that no source scan would see.
     */
    static List<Path> collectResources(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString();
                        String relative = root.relativize(path).toString().replace('\\', '/');
                        return name.endsWith(".json")
                                || name.endsWith(".gradle")
                                || name.endsWith(".accesswidener")
                                || relative.contains("/META-INF/services/")
                                || relative.contains("/src/main/resources/");
                    })
                    .sorted()
                    .toList();
        }
    }

    static List<Violation> analyseResources(ModuleRules rules, Path root, List<Path> resources)
            throws IOException {
        List<Violation> violations = new ArrayList<>();
        for (Path resource : resources) {
            String relative = root.relativize(resource).toString().replace('\\', '/');
            ModuleRules.Module module = rules.moduleForPath(relative);
            if (module == null) {
                continue;
            }
            String path = relative.substring(module.sourceRoot().length() + 1);
            boolean test = isTestSource(module, relative);
            // The path itself can carry a name: a service is named by its file, and a data pack by its folder.
            analyseText(rules, module, relative, path, 1, path, test, "PATH", violations);
            // A binary asset can still be in the wrong registry namespace. Only its contents are opaque.
            if (BINARY_ENDINGS.stream().anyMatch(resource.getFileName().toString()::endsWith)) {
                continue;
            }
            // Read byte for byte: every name a rule looks for is plain ASCII, and a file in another encoding must not
            // stop the scan.
            List<String> lines = Files.readAllLines(resource, StandardCharsets.ISO_8859_1);
            for (int index = 0; index < lines.size(); index++) {
                analyseText(rules, module, relative, path, index + 1, lines.get(index), test,
                        SourceUnit.Origin.RESOURCE.name(), violations);
            }
        }
        return violations;
    }

    /** One reference is one violation: a text rule is only asked where no refused class name explains the text. */
    private static void analyseText(ModuleRules rules, ModuleRules.Module module, String relative, String path,
                                    int line, String text, boolean test, String origin, List<Violation> violations) {
        int before = violations.size();
        for (String name : rules.namesIn(text)) {
            ModuleRules.Decision decision = rules.resolveFrom(module, path, name, test);
            if (!decision.allowed()) {
                violations.add(new Violation(relative, line, decision.code(), module.id(), name, origin));
            }
        }
        if (violations.size() == before) {
            ModuleRules.Decision decision = rules.resolveText(module, path, text, test);
            if (!decision.allowed()) {
                violations.add(new Violation(relative, line, decision.code(), module.id(), decision.detail(), origin));
            }
        }
    }

    static List<Violation> analyse(ModuleRules rules, List<SourceUnit> units) {
        List<Violation> violations = new ArrayList<>();
        for (SourceUnit unit : units) {
            ModuleRules.Module module = rules.moduleForPath(unit.relativePath());
            if (module == null) {
                violations.add(new Violation(unit.relativePath(), 1, "FILE_OUTSIDE_MODULE", "-",
                        unit.relativePath(), "PATH"));
                continue;
            }
            if (unit.declaredPackage().isEmpty()) {
                violations.add(new Violation(unit.relativePath(), 1, "MISSING_PACKAGE_DECLARATION", module.id(),
                        "-", "PACKAGE"));
            } else if (!ModuleRules.prefixMatches(module.packagePrefix(), unit.declaredPackage())) {
                violations.add(new Violation(unit.relativePath(), unit.declaredPackageLine(),
                        "PACKAGE_OUTSIDE_MODULE", module.id(), unit.declaredPackage(), "PACKAGE"));
            }
            for (SourceUnit.Reference reference : unit.references()) {
                if (reference.origin() == SourceUnit.Origin.PUBLIC_SIGNATURE) {
                    ModuleRules.Decision exposure = rules.resolveSignature(module, reference.symbol());
                    if (!exposure.allowed()) {
                        violations.add(new Violation(unit.relativePath(), reference.line(), exposure.code(),
                                module.id(), reference.symbol(), reference.origin().name()));
                    }
                    continue;
                }
                ModuleRules.Decision decision = rules.resolveFrom(module, unit.className(), reference.symbol(),
                        isTestSource(module, unit.relativePath()));
                if (!decision.allowed()) {
                    violations.add(new Violation(unit.relativePath(), reference.line(), decision.code(),
                            module.id(), reference.symbol(), reference.origin().name()));
                }
            }
        }
        return violations;
    }

    private static boolean isTestSource(ModuleRules.Module module, String relativePath) {
        return relativePath.replace('\\', '/').startsWith(module.sourceRoot() + "/src/test/");
    }

    /**
     * Writes a compliant synthetic tree so the scan cost can be measured at a
     * source-tree size the gameplay mod is not expected to exceed soon.
     */
    static void generateSyntheticTree(Path root, int fileCount) throws IOException {
        String[] modules = {
            "voidcraft-model/dev/voidcraft/model",
            "voidcraft-domain/dev/voidcraft/domain",
            "voidcraft-application/dev/voidcraft/application",
            "voidcraft-replication/dev/voidcraft/replication",
            "voidcraft-adapter-vs/dev/voidcraft/adapter/vs"
        };
        String[] packages = {
            "dev.voidcraft.model",
            "dev.voidcraft.domain",
            "dev.voidcraft.application",
            "dev.voidcraft.replication",
            "dev.voidcraft.adapter.vs"
        };
        for (int index = 0; index < fileCount; index++) {
            int slot = index % modules.length;
            Path directory = root.resolve(modules[slot]);
            Files.createDirectories(directory);
            String type = "SyntheticType" + index;
            StringBuilder body = new StringBuilder();
            body.append("package ").append(packages[slot]).append(";\n\n");
            body.append("import java.util.List;\n");
            body.append("import java.util.Map;\n\n");
            body.append("final class ").append(type).append(" {\n");
            for (int method = 0; method < 8; method++) {
                body.append("    List<Map<String, Long>> value").append(method)
                        .append("() {\n        return java.util.List.of();\n    }\n");
            }
            body.append("}\n");
            Files.writeString(directory.resolve(type + ".java"), body.toString(), StandardCharsets.UTF_8);
        }
    }

    private static Map<String, String> parseOptions(String[] args) {
        Map<String, String> options = new LinkedHashMap<>();
        int index = 0;
        while (index < args.length) {
            String argument = args[index];
            if (!argument.startsWith("--")) {
                throw new IllegalArgumentException("unexpected argument " + argument);
            }
            String key = argument.substring(2);
            if (index + 1 >= args.length || args[index + 1].startsWith("--")) {
                throw new IllegalArgumentException("option --" + key + " requires a value");
            }
            options.put(key, args[index + 1]);
            index += 2;
        }
        return options;
    }

    private static String require(Map<String, String> options, String key) {
        String value = options.get(key);
        if (value == null) {
            throw new IllegalArgumentException("missing required option --" + key);
        }
        return value;
    }
}

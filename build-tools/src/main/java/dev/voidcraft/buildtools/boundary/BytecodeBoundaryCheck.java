package dev.voidcraft.buildtools.boundary;

import dev.voidcraft.verification.issue2.boundary.ModuleRules;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * The authoritative ADR-0002 boundary gate.
 *
 * <p>ADR-0002 accepted a source-level rule engine and stated its own limits
 * plainly: it cannot see a type inferred through {@code var}, a generated
 * source, or a Kotlin declaration that is public without saying so. It then made
 * closing that gap an Issue #4 obligation — "add a bytecode-level dependency
 * check over the compiled classes as the authoritative gate, with this source
 * scan kept as the fast pre-commit lint". This class is that gate.</p>
 *
 * <p>A class is attributed to a module by its own package rather than by which
 * output directory it came from, because the six platform modules share one
 * compilation unit. Package prefixes are unique per module and resolved
 * longest-first, so {@code dev.voidcraft.adapter.vs.client} belongs to
 * {@code voidcraft-adapter-vs-client} and not to {@code voidcraft-adapter-vs}.</p>
 *
 * <p>Honest limits, so nobody reads more into a green run than it earns: a
 * reference assembled at runtime from string fragments is invisible here, and so
 * is one that only exists in a resource this gate does not read. A name the
 * compiler could join is one string by now and is found, as is the first part of
 * one that is finished at runtime, if that part already carries the refused
 * prefix. The ADR-0002 source scan reads the resources; the two gates are
 * complementary and both run in CI.</p>
 */
public final class BytecodeBoundaryCheck {

    public record Violation(String className, String code, String module, String symbol, String origin) {

        String render() {
            return className + ": " + code
                    + " module=" + module
                    + " ref=" + symbol
                    + " origin=" + origin;
        }
    }

    private static final String ORIGIN_REFERENCE = "BYTECODE";
    private static final String ORIGIN_SIGNATURE = "BYTECODE_PUBLIC_SIGNATURE";
    private static final String ORIGIN_CONSTANT = "BYTECODE_CONSTANT";
    private static final String ORIGIN_PACKAGE = "PACKAGE";

    private record ClassRoot(Path path, boolean testSource) {
    }

    private BytecodeBoundaryCheck() {
    }

    /**
     * Resolves every reference in every Voidcraft class found under
     * {@code classRoots}. Classes that no declared module owns — platform
     * artifacts, test fixtures, build tooling — are not Voidcraft modules and are
     * skipped rather than judged against rules that were never written for them.
     */
    public static List<Violation> analyse(ModuleRules rules, List<Path> classRoots) throws IOException {
        return analyse(rules, classRoots, List.of());
    }

    /** Test roots may use only the rules explicitly marked `permit-test`. */
    static List<Violation> analyse(ModuleRules rules, List<Path> classRoots, List<Path> testClassRoots)
            throws IOException {
        List<Violation> violations = new ArrayList<>();
        List<ClassRoot> roots = new ArrayList<>();
        classRoots.forEach(root -> roots.add(new ClassRoot(root, false)));
        testClassRoots.forEach(root -> roots.add(new ClassRoot(root, true)));

        // The first package segment every declared module shares. A class under
        // that root that no module owns is a misplaced Voidcraft file, not a
        // foreign artifact, and must not be skipped. This mirrors how the
        // ADR-0002 source scan decides the same question.
        Set<String> voidcraftRoots = new TreeSet<>();
        for (ModuleRules.Module module : rules.modules()) {
            voidcraftRoots.add(firstSegment(module.packagePrefix()));
        }

        for (ClassRoot classRoot : roots) {
            Path root = classRoot.path();
            if (!Files.isDirectory(root)) {
                continue;
            }
            List<Path> classFiles;
            try (Stream<Path> walk = Files.walk(root)) {
                classFiles = walk.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().endsWith(".class"))
                        .filter(path -> !path.getFileName().toString().equals("module-info.class"))
                        .sorted()
                        .toList();
            }

            for (Path classFile : classFiles) {
                ClassFile parsed;
                try (InputStream input = Files.newInputStream(classFile)) {
                    parsed = ClassFile.read(input);
                } catch (IOException failure) {
                    throw new IOException("could not read " + classFile + ": " + failure.getMessage(), failure);
                }

                ModuleRules.Module module = rules.owningModuleOfPackage(parsed.binaryName());
                if (module == null) {
                    if (voidcraftRoots.contains(firstSegment(parsed.binaryName()))) {
                        // Exempting this would exempt it from every rule at once,
                        // which is the opposite of what an unowned package deserves.
                        violations.add(new Violation(parsed.binaryName(), "PACKAGE_OUTSIDE_MODULE",
                                "-", packageOf(parsed.binaryName()), ORIGIN_PACKAGE));
                    }
                    continue;
                }

                for (String reference : parsed.referencedTypes()) {
                    ModuleRules.Decision decision = rules.resolveFrom(module, parsed.binaryName(), reference,
                            classRoot.testSource());
                    if (!decision.allowed()) {
                        violations.add(new Violation(parsed.binaryName(), decision.code(),
                                module.id(), reference, ORIGIN_REFERENCE));
                    }
                }

                violations.addAll(analyseConstants(rules, module, parsed, classRoot.testSource()));

                for (String exposed : parsed.exposedTypes()) {
                    ModuleRules.Decision decision = rules.resolveSignature(module, exposed);
                    if (!decision.allowed()) {
                        violations.add(new Violation(parsed.binaryName(), decision.code(),
                                module.id(), exposed, ORIGIN_SIGNATURE));
                    }
                }
            }
        }

        violations.sort(Comparator.comparing(Violation::className)
                .thenComparing(Violation::code)
                .thenComparing(Violation::symbol)
                .thenComparing(Violation::origin));
        return violations;
    }

    /**
     * Names held as text rather than as references: a string given to {@code Class.forName}, a mixin's target, an item
     * id. A class that refers to a type also holds its name as text, so a name already reported as a reference is not
     * reported again, and a class may always hold its own.
     */
    private static Set<Violation> analyseConstants(ModuleRules rules, ModuleRules.Module module, ClassFile parsed,
                                                   boolean testSource) {
        Set<Violation> violations = new LinkedHashSet<>();
        String className = parsed.binaryName();
        for (String constant : parsed.constants()) {
            boolean refused = false;
            for (String name : rules.namesIn(constant)) {
                ModuleRules.Decision decision = rules.resolveFrom(module, className, name, testSource);
                if (decision.allowed() || name.equals(className)) {
                    continue;
                }
                refused = true;
                if (!parsed.referencedTypes().contains(name)) {
                    violations.add(new Violation(className, decision.code(), module.id(), name, ORIGIN_CONSTANT));
                }
            }
            ModuleRules.Decision text = rules.resolveText(module, className, constant, testSource);
            if (!refused && !text.allowed()) {
                violations.add(new Violation(className, text.code(), module.id(), text.detail(), ORIGIN_CONSTANT));
            }
        }
        return violations;
    }

    private static String firstSegment(String qualified) {
        int dot = qualified.indexOf('.');
        return dot < 0 ? qualified : qualified.substring(0, dot);
    }

    private static String packageOf(String binaryName) {
        int dot = binaryName.lastIndexOf('.');
        return dot < 0 ? "" : binaryName.substring(0, dot);
    }


    public static void main(String[] args) {
        try {
            System.exit(run(args));
        } catch (IllegalArgumentException usage) {
            System.err.println("bytecode-boundary-check: " + usage.getMessage());
            System.exit(2);
        } catch (IOException failure) {
            System.err.println("bytecode-boundary-check: I/O failure: " + failure);
            System.exit(2);
        }
    }

    /** Package-private so the exit codes and report output CI depends on are tested. */
    static int run(String[] args) throws IOException {
        Path rulesFile = null;
        Path reportFile = null;
        Path expectFile = null;
        List<Path> classRoots = new ArrayList<>();
        List<Path> testClassRoots = new ArrayList<>();

        for (int index = 0; index < args.length; index += 2) {
            if (index + 1 >= args.length) {
                throw new IllegalArgumentException("option " + args[index] + " requires a value");
            }
            String value = args[index + 1];
            switch (args[index]) {
                case "--rules" -> rulesFile = Path.of(value);
                case "--classes" -> classRoots.add(Path.of(value));
                case "--test-classes" -> testClassRoots.add(Path.of(value));
                case "--report" -> reportFile = Path.of(value);
                case "--expect" -> expectFile = Path.of(value);
                default -> throw new IllegalArgumentException("unknown option " + args[index]);
            }
        }
        if (rulesFile == null) {
            throw new IllegalArgumentException("missing required option --rules");
        }
        if (classRoots.isEmpty()) {
            throw new IllegalArgumentException("at least one --classes root is required");
        }

        ModuleRules rules = ModuleRules.parse(rulesFile);
        long startNanos = System.nanoTime();
        List<Violation> violations = analyse(rules, classRoots, testClassRoots);
        long elapsedNanos = System.nanoTime() - startNanos;

        List<String> report = new ArrayList<>();
        report.add("# bytecode-boundary-check report");
        report.add("rules: " + rulesFile);
        report.add("classRoots: " + classRoots.size());
        for (Path root : classRoots) {
            report.add("  root: " + root);
        }
        for (Path root : testClassRoots) {
            report.add("  testRoot: " + root);
        }
        report.add("violations: " + violations.size());
        report.add("elapsedMillis: " + (elapsedNanos / 1_000_000));
        report.add("");
        violations.forEach(violation -> report.add(violation.render()));
        while (!report.isEmpty() && report.get(report.size() - 1).isEmpty()) {
            report.remove(report.size() - 1);
        }

        String rendered = String.join(System.lineSeparator(), report) + System.lineSeparator();
        System.out.print(rendered);
        if (reportFile != null) {
            if (reportFile.getParent() != null) {
                Files.createDirectories(reportFile.getParent());
            }
            Files.writeString(reportFile, rendered, StandardCharsets.UTF_8);
        }

        if (expectFile != null) {
            List<String> expected = Files.readAllLines(expectFile, StandardCharsets.UTF_8).stream()
                    .map(String::trim)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .sorted()
                    .toList();
            List<String> actual = violations.stream().map(Violation::render).sorted().toList();
            List<String> missing = expected.stream().filter(line -> !actual.contains(line)).toList();
            List<String> unexpected = actual.stream().filter(line -> !expected.contains(line)).toList();
            if (missing.isEmpty() && unexpected.isEmpty()) {
                System.out.println("EXPECTATION MATCH: " + expected.size() + " seeded violations detected exactly.");
                return 0;
            }
            missing.forEach(line -> System.out.println("MISSING (seeded but not detected): " + line));
            unexpected.forEach(line -> System.out.println("UNEXPECTED (detected but not seeded): " + line));
            return 1;
        }

        if (violations.isEmpty()) {
            System.out.println("CLEAN: no module boundary violations in compiled classes.");
            return 0;
        }
        return 1;
    }
}

package dev.voidcraft.verification.issue2.boundary;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Parsed form of {@code rules/module-rules.txt}, the machine-readable version of
 * the ADR-0002 module boundary.
 *
 * <p>This type carries no Voidcraft gameplay meaning. It exists so the boundary
 * rule can be executed instead of merely asserted in prose.</p>
 */
public final class ModuleRules {

    public enum ExternalPolicy {
        ALLOWLIST,
        OPEN
    }

    public record Module(String id, String sourceRoot, String packagePrefix, ExternalPolicy externalPolicy) {
    }

    /** A {@code permit}, {@code permit-test}, {@code external} or {@code forbid} prefix rule. */
    public record PrefixRule(String moduleId, String prefix, boolean allowed, String code, boolean testOnly) {

        boolean appliesTo(String candidateModuleId) {
            return "*".equals(moduleId) || moduleId.equals(candidateModuleId);
        }

        boolean moduleSpecific() {
            return !"*".equals(moduleId);
        }
    }

    /**
     * A {@code confine} rule: inside {@code moduleId}, only {@code allowedFrom} and the packages below it may name
     * {@code prefix}. An {@code allow} edge opens a whole module; this narrows one again to a single package of it.
     */
    public record ConfineRule(String moduleId, String prefix, String allowedFrom, String code) {
    }

    /** Outcome of resolving one reference against the rule set. */
    public record Decision(boolean allowed, String code, String detail) {

        static Decision ok() {
            return new Decision(true, "", "");
        }

        static Decision denied(String code, String detail) {
            return new Decision(false, code, detail);
        }
    }

    private final List<Module> modulesByRootLength;
    private final List<Module> modulesByPackageLength;
    private final Map<String, Module> byId;
    private final Map<String, Set<String>> allowedEdges;
    private final List<PrefixRule> prefixRules;
    private final List<PrefixRule> signatureRules;
    private final List<ConfineRule> confineRules;
    private final Set<String> referenceRoots;

    private ModuleRules(List<Module> modules,
                        Map<String, Set<String>> allowedEdges,
                        List<PrefixRule> prefixRules,
                        List<PrefixRule> signatureRules,
                        List<ConfineRule> confineRules) {
        this.signatureRules = signatureRules;
        this.confineRules = confineRules;
        this.byId = new LinkedHashMap<>();
        for (Module module : modules) {
            this.byId.put(module.id(), module);
        }
        this.modulesByRootLength = new ArrayList<>(modules);
        this.modulesByRootLength.sort(Comparator.comparingInt((Module m) -> m.sourceRoot().length()).reversed());
        this.modulesByPackageLength = new ArrayList<>(modules);
        this.modulesByPackageLength.sort(Comparator.comparingInt((Module m) -> m.packagePrefix().length()).reversed());
        this.allowedEdges = allowedEdges;
        this.prefixRules = prefixRules;

        Set<String> roots = new TreeSet<>();
        for (Module module : modules) {
            roots.add(firstSegment(module.packagePrefix()));
        }
        for (PrefixRule rule : prefixRules) {
            roots.add(firstSegment(rule.prefix()));
        }
        for (PrefixRule rule : signatureRules) {
            roots.add(firstSegment(rule.prefix()));
        }
        this.referenceRoots = roots;
    }

    /**
     * Resolves a reference that appears in a public or protected declaration.
     * Returns a denial when a signature rule forbids exposing it, even if the
     * module is allowed to use the type internally.
     */
    public Decision resolveSignature(Module from, String reference) {
        PrefixRule best = null;
        for (PrefixRule rule : signatureRules) {
            if (!rule.appliesTo(from.id()) || !prefixMatches(rule.prefix(), reference)) {
                continue;
            }
            if (best == null || betterMatch(rule, best)) {
                best = rule;
            }
        }
        if (best != null && !best.allowed()) {
            return Decision.denied(best.code(), best.prefix());
        }
        return Decision.ok();
    }

    /** Every prefix any rule mentions, for scanning non-source resources. */
    public Set<String> allRulePrefixes() {
        Set<String> prefixes = new TreeSet<>();
        for (PrefixRule rule : prefixRules) {
            if (!rule.allowed()) {
                prefixes.add(rule.prefix());
            }
        }
        for (PrefixRule rule : signatureRules) {
            if (!rule.allowed()) {
                prefixes.add(rule.prefix());
            }
        }
        return Set.copyOf(prefixes);
    }

    public List<Module> modules() {
        return List.copyOf(byId.values());
    }

    /**
     * Package roots that a fully qualified in-code reference must start with to
     * be analysed. Imports are always analysed; this set only bounds the
     * heuristic scan of qualified names inside method bodies so that ordinary
     * field chains are not misread as package names.
     */
    public Set<String> referenceRoots() {
        return Set.copyOf(referenceRoots);
    }

    public Module moduleForPath(String relativePath) {
        String normalised = relativePath.replace('\\', '/');
        for (Module module : modulesByRootLength) {
            String root = module.sourceRoot();
            if (normalised.equals(root) || normalised.startsWith(root + "/")) {
                return module;
            }
        }
        return null;
    }

    public Module owningModuleOfPackage(String reference) {
        for (Module module : modulesByPackageLength) {
            if (prefixMatches(module.packagePrefix(), reference)) {
                return module;
            }
        }
        return null;
    }

    /**
     * Resolves one reference made by a class or package of {@code from}, the {@code confine} rules included. A test may
     * name what production code may not: it checks the confined code from outside.
     */
    public Decision resolveFrom(Module from, String referrer, String reference, boolean testSource) {
        if (!testSource) {
            for (ConfineRule rule : confineRules) {
                if (rule.moduleId().equals(from.id()) && prefixMatches(rule.prefix(), reference)
                        && !prefixMatches(rule.allowedFrom(), referrer)) {
                    return Decision.denied(rule.code(), rule.prefix());
                }
            }
        }
        return resolve(from, reference, testSource);
    }

    /**
     * Resolves one reference that no package made, such as one in a resource, against the module's own rules. The
     * {@code confine} rules say which package may name something, so they do not apply here.
     */
    public Decision resolve(Module from, String reference) {
        return resolve(from, reference, false);
    }

    /** A test-only permit cannot open the same reference in production source or bytecode. */
    public Decision resolve(Module from, String reference, boolean testSource) {
        Module owner = owningModuleOfPackage(reference);
        if (owner != null) {
            if (owner.id().equals(from.id())) {
                return Decision.ok();
            }
            Set<String> allowed = allowedEdges.getOrDefault(from.id(), Set.of());
            if (allowed.contains(owner.id())) {
                return Decision.ok();
            }
            return Decision.denied("DISALLOWED_MODULE_DEPENDENCY", owner.id());
        }

        PrefixRule best = null;
        for (PrefixRule rule : prefixRules) {
            if ((rule.testOnly() && !testSource)
                    || !rule.appliesTo(from.id()) || !prefixMatches(rule.prefix(), reference)) {
                continue;
            }
            if (best == null || betterMatch(rule, best)) {
                best = rule;
            }
        }
        if (best != null) {
            return best.allowed() ? Decision.ok() : Decision.denied(best.code(), best.prefix());
        }

        String root = firstSegment(reference);
        for (Module module : modulesByPackageLength) {
            if (firstSegment(module.packagePrefix()).equals(root) && reference.contains(".")) {
                // A dev.voidcraft.* reference that no declared module owns.
                return Decision.denied("UNKNOWN_VOIDCRAFT_MODULE", reference);
            }
        }

        if (from.externalPolicy() == ExternalPolicy.OPEN) {
            return Decision.ok();
        }
        return Decision.denied("UNDECLARED_EXTERNAL", reference);
    }

    private static boolean betterMatch(PrefixRule candidate, PrefixRule incumbent) {
        int lengthDelta = candidate.prefix().length() - incumbent.prefix().length();
        if (lengthDelta != 0) {
            return lengthDelta > 0;
        }
        if (candidate.moduleSpecific() != incumbent.moduleSpecific()) {
            return candidate.moduleSpecific();
        }
        // Same scope and same length: the stricter rule wins so an accidental
        // duplicate can never silently open a boundary.
        return !candidate.allowed() && incumbent.allowed();
    }

    public static boolean prefixMatches(String prefix, String reference) {
        return reference.equals(prefix) || reference.startsWith(prefix + ".");
    }

    private static String firstSegment(String qualified) {
        int dot = qualified.indexOf('.');
        return dot < 0 ? qualified : qualified.substring(0, dot);
    }

    private static String stripTrailingDot(String value) {
        String trimmed = value;
        while (trimmed.endsWith(".")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    public static ModuleRules parse(Path rulesFile) throws IOException {
        List<Module> modules = new ArrayList<>();
        Map<String, Set<String>> edges = new LinkedHashMap<>();
        List<PrefixRule> prefixRules = new ArrayList<>();
        List<PrefixRule> signatureRules = new ArrayList<>();
        List<ConfineRule> confineRules = new ArrayList<>();
        List<String> lines = Files.readAllLines(rulesFile, StandardCharsets.UTF_8);

        for (int index = 0; index < lines.size(); index++) {
            String raw = lines.get(index);
            int hash = raw.indexOf('#');
            String line = (hash < 0 ? raw : raw.substring(0, hash)).trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = line.split("\\s+");
            String where = rulesFile.getFileName() + ":" + (index + 1);
            switch (parts[0]) {
                case "module" -> {
                    require(parts.length == 5, where, "module <id> <source-root> <package-prefix> <allowlist|open>");
                    ExternalPolicy policy = switch (parts[4].toLowerCase(Locale.ROOT)) {
                        case "allowlist" -> ExternalPolicy.ALLOWLIST;
                        case "open" -> ExternalPolicy.OPEN;
                        default -> throw new IllegalArgumentException(where + ": unknown external policy " + parts[4]);
                    };
                    modules.add(new Module(parts[1], stripTrailingSlash(parts[2]), stripTrailingDot(parts[3]), policy));
                }
                case "allow" -> {
                    require(parts.length == 3, where, "allow <from-module> <to-module>");
                    edges.computeIfAbsent(parts[1], key -> new LinkedHashSet<>()).add(parts[2]);
                }
                case "external", "permit", "permit-test" -> {
                    require(parts.length == 3, where, parts[0] + " <module-id|*> <package-prefix>");
                    prefixRules.add(new PrefixRule(parts[1], stripTrailingDot(parts[2]), true, "",
                            "permit-test".equals(parts[0])));
                }
                case "forbid" -> {
                    require(parts.length == 4, where, "forbid <module-id|*> <package-prefix> <code>");
                    prefixRules.add(new PrefixRule(parts[1], stripTrailingDot(parts[2]), false, parts[3], false));
                }
                case "signature-forbid" -> {
                    require(parts.length == 4, where,
                            "signature-forbid <module-id|*> <package-prefix> <code>");
                    signatureRules.add(new PrefixRule(parts[1], stripTrailingDot(parts[2]), false, parts[3], false));
                }
                case "confine" -> {
                    require(parts.length == 5, where,
                            "confine <module-id> <package-prefix> <allowed-from-package> <code>");
                    confineRules.add(new ConfineRule(parts[1], stripTrailingDot(parts[2]), stripTrailingDot(parts[3]),
                            parts[4]));
                }
                default -> throw new IllegalArgumentException(where + ": unknown directive " + parts[0]);
            }
        }

        Set<String> ids = new LinkedHashSet<>();
        for (Module module : modules) {
            if (!ids.add(module.id())) {
                throw new IllegalArgumentException("duplicate module id " + module.id());
            }
        }
        for (Map.Entry<String, Set<String>> edge : edges.entrySet()) {
            requireKnownModule(ids, edge.getKey());
            for (String target : edge.getValue()) {
                requireKnownModule(ids, target);
            }
        }
        for (PrefixRule rule : prefixRules) {
            if (!"*".equals(rule.moduleId())) {
                requireKnownModule(ids, rule.moduleId());
            }
        }
        for (PrefixRule rule : signatureRules) {
            if (!"*".equals(rule.moduleId())) {
                requireKnownModule(ids, rule.moduleId());
            }
        }
        for (ConfineRule rule : confineRules) {
            requireKnownModule(ids, rule.moduleId());
        }
        List<String> cycle = findCycle(ids, edges);
        if (cycle != null) {
            throw new IllegalArgumentException("declared module dependency graph contains a cycle: "
                    + String.join(" -> ", cycle));
        }
        return new ModuleRules(modules, edges, prefixRules, signatureRules, confineRules);
    }

    private static String stripTrailingSlash(String value) {
        String trimmed = value.replace('\\', '/');
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static void require(boolean condition, String where, String expected) {
        if (!condition) {
            throw new IllegalArgumentException(where + ": expected " + expected);
        }
    }

    private static void requireKnownModule(Set<String> ids, String id) {
        if (!ids.contains(id)) {
            throw new IllegalArgumentException("rule references unknown module id " + id);
        }
    }

    private static List<String> findCycle(Set<String> ids, Map<String, Set<String>> edges) {
        Set<String> settled = new LinkedHashSet<>();
        for (String start : ids) {
            if (settled.contains(start)) {
                continue;
            }
            Deque<String> path = new ArrayDeque<>();
            Set<String> onPath = new LinkedHashSet<>();
            List<String> cycle = visit(start, edges, settled, onPath, path);
            if (cycle != null) {
                return cycle;
            }
        }
        return null;
    }

    private static List<String> visit(String node,
                                      Map<String, Set<String>> edges,
                                      Set<String> settled,
                                      Set<String> onPath,
                                      Deque<String> path) {
        if (onPath.contains(node)) {
            List<String> cycle = new ArrayList<>(path);
            cycle.add(node);
            return cycle;
        }
        if (settled.contains(node)) {
            return null;
        }
        onPath.add(node);
        path.addLast(node);
        for (String next : edges.getOrDefault(node, Set.of())) {
            List<String> cycle = visit(next, edges, settled, onPath, path);
            if (cycle != null) {
                return cycle;
            }
        }
        path.removeLast();
        onPath.remove(node);
        settled.add(node);
        return null;
    }
}

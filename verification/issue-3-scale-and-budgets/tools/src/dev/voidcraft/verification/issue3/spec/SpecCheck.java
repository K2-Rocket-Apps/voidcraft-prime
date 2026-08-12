package dev.voidcraft.verification.issue3.spec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Command-line entry point for the budget specification checker.
 *
 * <pre>
 *   SpecCheck --spec spec/voidcraft-budgets.txt
 *             [--mutations spec/negative/mutations.txt]
 *             [--report out.txt]
 * </pre>
 *
 * <p>Exit status 0 means the approved specification reported zero findings,
 * every mutation produced exactly the rule codes it declared, and every declared
 * rule code was fired by at least one mutation.</p>
 */
public final class SpecCheck {

    private SpecCheck() {
    }

    public static void main(String[] args) throws IOException {
        Path specPath = null;
        Path mutationsPath = null;
        Path reportPath = null;
        for (int index = 0; index + 1 < args.length; index += 2) {
            switch (args[index]) {
                case "--spec" -> specPath = Path.of(args[index + 1]);
                case "--mutations" -> mutationsPath = Path.of(args[index + 1]);
                case "--report" -> reportPath = Path.of(args[index + 1]);
                default -> throw new IllegalArgumentException("unknown argument: " + args[index]);
            }
        }
        if (specPath == null) {
            throw new IllegalArgumentException("--spec is required");
        }

        List<String> approved = Files.readAllLines(specPath, StandardCharsets.UTF_8);
        List<String> report = new ArrayList<>();
        report.add("# voidcraft budget specification check");
        report.add("spec: " + specPath.getFileName());
        report.add("specLines: " + approved.size());
        report.add("declaredRuleCodes: " + SpecRules.ALL_CODES.size());

        List<Finding> approvedFindings = SpecRules.evaluate(Spec.parse(approved));
        report.add("approvedFindings: " + approvedFindings.size());
        for (Finding finding : approvedFindings) {
            report.add("  " + finding.render());
        }
        int failures = approvedFindings.size();

        if (mutationsPath != null) {
            List<Mutations.Mutation> mutations = Mutations.parse(
                    Files.readAllLines(mutationsPath, StandardCharsets.UTF_8));
            Set<String> covered = new LinkedHashSet<>();
            report.add("");
            report.add("mutations: " + mutations.size());
            for (Mutations.Mutation mutation : mutations) {
                Mutations.Applied applied = Mutations.apply(mutation, approved);
                Set<String> produced = new TreeSet<>();
                for (Finding finding : SpecRules.evaluate(Spec.parse(applied.lines()))) {
                    produced.add(finding.code());
                }
                boolean matched = produced.equals(mutation.expected());
                if (matched) {
                    covered.addAll(produced);
                } else {
                    failures++;
                }
                report.add("  " + (matched ? "DETECTED " : "MISMATCH ") + mutation.id()
                        + " expected=" + mutation.expected() + " produced=" + produced);
            }
            Set<String> uncovered = new TreeSet<>(SpecRules.ALL_CODES);
            uncovered.removeAll(covered);
            report.add("");
            report.add("ruleCodesCovered: " + covered.size() + "/" + SpecRules.ALL_CODES.size());
            if (!uncovered.isEmpty()) {
                failures++;
                report.add("UNCOVERED RULE CODES: " + uncovered);
            }
        }

        report.add("");
        report.add(failures == 0 ? "RESULT: PASS" : "RESULT: FAIL (" + failures + ")");
        String rendered = String.join(System.lineSeparator(), report) + System.lineSeparator();
        System.out.print(rendered);
        if (reportPath != null) {
            Files.writeString(reportPath, rendered, StandardCharsets.UTF_8);
        }
        System.exit(failures == 0 ? 0 : 1);
    }
}

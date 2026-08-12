package dev.voidcraft.verification.issue3.spec;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Negative fixtures for the specification rule engine.
 *
 * <p>Thirty near-copies of a six-hundred-line budget file would be unreviewable,
 * so each negative fixture is one surgical edit applied to the approved file in
 * memory. A mutation names the exact set of rule codes it must produce; the run
 * fails if the produced set differs in either direction, and it fails again if
 * any declared rule code has no mutation that fires it. That is what makes the
 * checker's clean report on the approved file evidence rather than an
 * assertion.</p>
 *
 * <p>A selector must match exactly one line of the approved file. A mutation
 * whose selector matches none or several is a defect in the fixture, not a
 * finding, and aborts the run.</p>
 */
public final class Mutations {

    public record Mutation(String id, Set<String> expected, String operation, String selector,
                           String replacement, int line) {
    }

    public record Applied(Mutation mutation, List<String> lines) {
    }

    private Mutations() {
    }

    public static List<Mutation> parse(List<String> lines) {
        List<Mutation> mutations = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (int index = 0; index < lines.size(); index++) {
            String raw = lines.get(index);
            String trimmed = raw.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            String[] fields = trimmed.split("\\|", -1);
            if (fields.length != 5) {
                throw new IllegalArgumentException("mutation line " + (index + 1)
                        + " must have 5 '|' separated fields, got " + fields.length + ": " + trimmed);
            }
            String id = fields[0].trim();
            if (!seen.add(id)) {
                throw new IllegalArgumentException("duplicate mutation id: " + id);
            }
            Set<String> expected = new TreeSet<>();
            for (String code : fields[1].trim().split("\\+")) {
                String candidate = code.trim();
                if (candidate.isEmpty()) {
                    continue;
                }
                if (!SpecRules.ALL_CODES.contains(candidate)) {
                    throw new IllegalArgumentException("mutation " + id + " expects undeclared code " + candidate);
                }
                expected.add(candidate);
            }
            if (expected.isEmpty()) {
                throw new IllegalArgumentException("mutation " + id + " declares no expected code");
            }
            mutations.add(new Mutation(id, expected, fields[2].trim(), fields[3].trim(),
                    fields[4].trim(), index + 1));
        }
        return mutations;
    }

    public static Applied apply(Mutation mutation, List<String> approved) {
        List<String> result = new ArrayList<>(approved);
        switch (mutation.operation()) {
            case "append" -> {
                if (!"-".equals(mutation.selector())) {
                    throw new IllegalArgumentException("mutation " + mutation.id()
                            + " uses append and must declare '-' as its selector");
                }
                result.add(mutation.replacement());
            }
            case "replace" -> result.set(uniqueIndex(mutation, approved), mutation.replacement());
            case "delete" -> {
                if (!"-".equals(mutation.replacement())) {
                    throw new IllegalArgumentException("mutation " + mutation.id()
                            + " uses delete and must declare '-' as its replacement");
                }
                result.remove(uniqueIndex(mutation, approved));
            }
            default -> throw new IllegalArgumentException("mutation " + mutation.id()
                    + " uses unknown operation " + mutation.operation());
        }
        return new Applied(mutation, result);
    }

    private static int uniqueIndex(Mutation mutation, List<String> approved) {
        int found = -1;
        for (int index = 0; index < approved.size(); index++) {
            if (normalise(approved.get(index)).startsWith(mutation.selector())) {
                if (found >= 0) {
                    throw new IllegalArgumentException("mutation " + mutation.id()
                            + " selector matches more than one line: '" + mutation.selector() + "'");
                }
                found = index;
            }
        }
        if (found < 0) {
            throw new IllegalArgumentException("mutation " + mutation.id()
                    + " selector matches no line: '" + mutation.selector() + "'");
        }
        return found;
    }

    private static String normalise(String line) {
        int comment = line.indexOf('#');
        String body = comment < 0 ? line : line.substring(0, comment);
        return body.trim().replaceAll("\\s+", " ");
    }
}

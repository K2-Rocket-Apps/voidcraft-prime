package dev.voidcraft.verification.issue3.harness;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The approved benchmark result format: an ordered set of {@code key=value}
 * lines, one per field of the report schema.
 *
 * <p>It is deliberately flat text rather than a structured format with a
 * library behind it. ADR-0001 pinned and checksummed the dependency graph, and a
 * benchmark result format is not a good reason to add to it. The format is
 * diffable, greppable, and archivable, and the regression gate parses it with
 * fifteen lines of code.</p>
 *
 * <p>{@code unmeasured} is a reserved value. A run that did not measure a field
 * says so, and {@link ReportSchema} refuses a report that carries the token
 * while claiming to assert an absolute or relative result. That is what stops a
 * harness feasibility run from being mistaken for a profiling run.</p>
 */
public record RunResult(Map<String, String> fields) {

    public static final String UNMEASURED = "unmeasured";

    public RunResult {
        fields = new LinkedHashMap<>(fields);
    }

    public String get(String field) {
        return fields.get(field);
    }

    public double number(String field) {
        String value = fields.get(field);
        if (value == null || UNMEASURED.equals(value)) {
            return Double.NaN;
        }
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException failure) {
            return Double.NaN;
        }
    }

    public List<String> render() {
        List<String> lines = new ArrayList<>(fields.size());
        for (Map.Entry<String, String> entry : fields.entrySet()) {
            lines.add(entry.getKey() + "=" + entry.getValue());
        }
        return lines;
    }

    public static RunResult parse(List<String> lines) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            int split = trimmed.indexOf('=');
            if (split <= 0) {
                throw new IllegalArgumentException("malformed result line: " + line);
            }
            fields.put(trimmed.substring(0, split), trimmed.substring(split + 1));
        }
        return new RunResult(fields);
    }

    /** Returns a copy with one field replaced, used by the gate scenarios. */
    public RunResult with(String field, String value) {
        Map<String, String> copy = new LinkedHashMap<>(fields);
        copy.put(field, value);
        return new RunResult(copy);
    }

    /** Returns a copy with one field removed, used to prove the schema refuses it. */
    public RunResult without(String field) {
        Map<String, String> copy = new LinkedHashMap<>(fields);
        copy.remove(field);
        return new RunResult(copy);
    }
}

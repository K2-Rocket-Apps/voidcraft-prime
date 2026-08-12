package dev.voidcraft.verification.issue3.harness;

import dev.voidcraft.verification.issue3.spec.Spec;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validates a benchmark result against the approved report schema.
 *
 * <p>This is the executable form of the Issue #3 acceptance criterion that
 * profiling reports must carry versions, JVM flags, fixture revision, warm-up,
 * run length, raw artifacts, and comparable before/after data. A report that
 * omits one of those is refused rather than reviewed.</p>
 *
 * <p>Three further rules exist because a schema that only checks for presence
 * can be satisfied by a placeholder:</p>
 *
 * <ul>
 *   <li>{@code assertion-mode} must be {@code absolute}, {@code relative}, or
 *       {@code instrument};</li>
 *   <li>a report claiming {@code absolute} must name the one hardware profile
 *       that declares {@code absolute-budgets yes}, so a tier budget cannot be
 *       declared met on a shared CI runner;</li>
 *   <li>a report claiming {@code absolute} or {@code relative} may not carry the
 *       {@code unmeasured} token in any required field, and a {@code relative}
 *       report must name a baseline artifact.</li>
 * </ul>
 */
public final class ReportSchema {

    public static final Set<String> ASSERTION_MODES = Set.of("absolute", "relative", "instrument");

    private ReportSchema() {
    }

    /** Returns one message per violation; an empty list means the report is acceptable. */
    public static List<String> validate(Spec spec, RunResult result) {
        List<String> problems = new ArrayList<>();
        for (Map.Entry<String, String> field : spec.reportFields().entrySet()) {
            if (!"required".equals(field.getValue())) {
                continue;
            }
            String value = result.get(field.getKey());
            if (value == null) {
                problems.add("missing required field: " + field.getKey());
            } else if (value.isBlank()) {
                problems.add("blank required field: " + field.getKey());
            }
        }

        String mode = result.get("assertion-mode");
        if (mode != null && !ASSERTION_MODES.contains(mode)) {
            problems.add("unknown assertion-mode: " + mode);
        }
        if ("absolute".equals(mode)) {
            String host = result.get("host-profile");
            Map<String, String> profile = host == null ? null : spec.hardware().get(host);
            if (profile == null || !"yes".equals(profile.get("absolute-budgets"))) {
                problems.add("absolute assertion on a host that is not the reference server: " + host);
            }
        }
        if ("absolute".equals(mode) || "relative".equals(mode)) {
            for (Map.Entry<String, String> field : spec.reportFields().entrySet()) {
                if (!"required".equals(field.getValue())) {
                    continue;
                }
                String value = result.get(field.getKey());
                if (RunResult.UNMEASURED.equals(value)) {
                    problems.add("asserted report carries the unmeasured token: " + field.getKey());
                }
            }
        }
        if ("relative".equals(mode)) {
            String baseline = result.get("baseline-artifact");
            if (baseline == null || baseline.isBlank() || "none".equals(baseline)) {
                problems.add("relative assertion with no baseline artifact to compare against");
            }
        }
        return problems;
    }
}

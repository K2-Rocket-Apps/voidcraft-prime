package dev.voidcraft.domain.conformance;

import java.util.List;
import java.util.Objects;

/** What one backend did against the whole contract suite. */
public record ConformanceReport(String backend, List<CheckResult> results) {

    public ConformanceReport {
        Objects.requireNonNull(backend, "backend");
        results = List.copyOf(Objects.requireNonNull(results, "results"));
    }

    /** One check's outcome, with enough detail to diagnose it from an evidence file alone. */
    public record CheckResult(String id, CheckOutcome outcome, String detail) {

        public CheckResult {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(detail, "detail");
        }
    }

    public long count(CheckOutcome outcome) {
        return results.stream().filter(result -> result.outcome() == outcome).count();
    }

    public List<CheckResult> failures() {
        return results.stream().filter(result -> result.outcome() == CheckOutcome.FAILED).toList();
    }

    public List<CheckResult> skips() {
        return results.stream().filter(result -> result.outcome() == CheckOutcome.SKIPPED).toList();
    }

    public boolean passed() {
        return failures().isEmpty();
    }

    /** The check ids in declaration order, so two backends' reports can be compared row by row. */
    public List<String> checkIds() {
        return results.stream().map(CheckResult::id).toList();
    }
}

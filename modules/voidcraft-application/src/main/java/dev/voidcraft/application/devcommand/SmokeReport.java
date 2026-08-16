package dev.voidcraft.application.devcommand;

import java.util.List;
import java.util.Objects;

/**
 * The result of one {@code smoke run}: every check, in order, and whether they all passed.
 *
 * @param checks every check this run performed, in the order it performed them
 * @param passedCount how many of {@link #checks()} passed
 */
public record SmokeReport(List<SmokeCheckLine> checks, int passedCount) {

    public SmokeReport {
        checks = List.copyOf(Objects.requireNonNull(checks, "checks"));
        if (passedCount < 0 || passedCount > checks.size()) {
            throw new IllegalArgumentException(
                    "passedCount " + passedCount + " out of range for " + checks.size() + " checks");
        }
    }

    /**
     * Whether every check in this report passed.
     *
     * @return true when {@link #passedCount()} equals the number of checks
     */
    public boolean allPassed() {
        return passedCount == checks.size();
    }
}

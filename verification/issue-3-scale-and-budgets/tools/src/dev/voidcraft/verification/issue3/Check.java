package dev.voidcraft.verification.issue3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Minimal assertion helpers. Nothing here depends on a test framework. */
public final class Check {

    private final List<String> passed = new ArrayList<>();

    public void that(boolean condition, String description) {
        if (!condition) {
            throw new SpecViolation("FAILED: " + description);
        }
        passed.add(description);
    }

    public void equal(Object actual, Object expected, String description) {
        if (!Objects.equals(actual, expected)) {
            throw new SpecViolation("FAILED: " + description
                    + " (expected " + expected + ", got " + actual + ")");
        }
        passed.add(description);
    }

    public void within(double actual, double expected, double tolerancePct, String description) {
        double error = expected == 0
                ? (actual == 0 ? 0 : Double.POSITIVE_INFINITY)
                : Math.abs(actual - expected) / Math.abs(expected) * 100.0;
        if (error > tolerancePct) {
            throw new SpecViolation(String.format(Locale.ROOT,
                    "FAILED: %s (expected %.6f, got %.6f, error %.4f%% > %.4f%%)",
                    description, expected, actual, error, tolerancePct));
        }
        passed.add(String.format(Locale.ROOT, "%s [error %.4f%% <= %.4f%%]",
                description, error, tolerancePct));
    }

    /** Asserts that {@code body} raises a {@link SpecViolation} mentioning {@code expectedFragment}. */
    public void violates(Runnable body, String expectedFragment, String description) {
        try {
            body.run();
        } catch (RuntimeException violation) {
            String message = String.valueOf(violation.getMessage());
            if (!message.contains(expectedFragment)) {
                throw new SpecViolation("FAILED: " + description
                        + " (expected a rejection mentioning '" + expectedFragment
                        + "', got '" + message + "')");
            }
            passed.add(description + " [rejected: " + message + "]");
            return;
        }
        throw new SpecViolation("FAILED: " + description + " (nothing was rejected)");
    }

    public List<String> passed() {
        return List.copyOf(passed);
    }
}

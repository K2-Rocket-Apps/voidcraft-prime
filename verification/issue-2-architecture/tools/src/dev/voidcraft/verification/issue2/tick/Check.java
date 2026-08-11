package dev.voidcraft.verification.issue2.tick;

import java.util.ArrayList;
import java.util.List;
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
            throw new SpecViolation("FAILED: " + description + " (expected " + expected + ", got " + actual + ")");
        }
        passed.add(description);
    }

    /** Asserts that {@code body} raises a {@link SpecViolation} mentioning {@code expectedFragment}. */
    public void violates(Runnable body, String expectedFragment, String description) {
        try {
            body.run();
        } catch (SpecViolation violation) {
            if (!violation.getMessage().contains(expectedFragment)) {
                throw new SpecViolation("FAILED: " + description
                        + " (expected a violation mentioning '" + expectedFragment
                        + "', got '" + violation.getMessage() + "')");
            }
            passed.add(description + " [rejected: " + violation.getMessage() + "]");
            return;
        }
        throw new SpecViolation("FAILED: " + description + " (no violation was raised)");
    }

    public List<String> passed() {
        return List.copyOf(passed);
    }
}

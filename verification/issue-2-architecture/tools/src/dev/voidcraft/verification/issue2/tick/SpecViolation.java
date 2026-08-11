package dev.voidcraft.verification.issue2.tick;

/**
 * Thrown when a rule that ADR-0002 states as an invariant is broken.
 *
 * <p>The harness raises this from the model itself rather than from a test
 * assertion, so a scenario cannot break an invariant quietly and still be
 * reported as a successful walkthrough.</p>
 */
public final class SpecViolation extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public SpecViolation(String message) {
        super(message);
    }
}

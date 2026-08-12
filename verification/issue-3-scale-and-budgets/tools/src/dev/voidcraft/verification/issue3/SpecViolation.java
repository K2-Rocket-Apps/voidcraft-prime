package dev.voidcraft.verification.issue3;

/** Thrown when a rule the specification states as an invariant is broken. */
public final class SpecViolation extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public SpecViolation(String message) {
        super(message);
    }
}

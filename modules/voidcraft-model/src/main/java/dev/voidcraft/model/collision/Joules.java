package dev.voidcraft.model.collision;

/**
 * Mechanical work in whole joules. This is the physical ledger's unit (master plan section 5.2); it is a distinct type
 * so that it can never be passed where game energy (EU) is expected. The only way to turn joules into EU is
 * {@link MechanicalToGameEnergy}.
 *
 * @param value joules, zero or more
 */
public record Joules(long value) {

    /** No joules. */
    public static final Joules ZERO = new Joules(0);

    public Joules {
        if (value < 0) {
            throw new IllegalArgumentException("joules must not be negative, got " + value);
        }
    }
}

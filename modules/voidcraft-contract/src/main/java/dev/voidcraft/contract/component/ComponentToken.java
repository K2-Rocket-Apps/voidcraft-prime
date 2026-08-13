package dev.voidcraft.contract.component;

/**
 * An opaque per-projection identifier for a component.
 *
 * <p>This is not {@link dev.voidcraft.model.component.ComponentKey}. Until Issue #34, entitled
 * projections copy the key value into this token. Possession of a token still grants nothing:
 * {@code ComponentCommands} refuse every {@code CLIENT} origin whether or not the value matches
 * a live key.
 *
 * @param value the token value, positive
 */
public record ComponentToken(long value) {

    public ComponentToken {
        if (value <= 0L) {
            throw new IllegalArgumentException("component token must be positive, got " + value);
        }
    }
}

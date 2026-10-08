package dev.voidcraft.model.crew;

/**
 * A server-minted crew task identity (ADR-0112).
 *
 * <p>Minted once by the task board and never reused while the server runs; a restart reserves every
 * persisted id before any new one is minted, exactly as repair work orders do.
 *
 * @param value the identity, positive
 */
public record CrewTaskId(long value) {

    public CrewTaskId {
        if (value <= 0L) {
            throw new IllegalArgumentException("crew task id must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "task#" + value;
    }
}

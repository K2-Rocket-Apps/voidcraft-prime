package dev.voidcraft.model.space;

/**
 * The identity of one sector transition.
 *
 * <p>Server-minted and monotonic within a run, and persisted with the transition so that a
 * restart continues past the highest id it loaded rather than reusing one. Idempotency is defined
 * against this value: replaying a commit for an id already committed is a no-op that reports
 * success, which is what makes the recovery path safe to run twice.
 *
 * @param value the id, positive; zero is refused so a default-initialised field cannot pass for a
 *     real transition
 */
public record TransitionId(long value) {

    public TransitionId {
        if (value <= 0L) {
            throw new IllegalArgumentException("transition id must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "transition#" + value;
    }
}

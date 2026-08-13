package dev.voidcraft.model.component;

/**
 * The optimistic-concurrency version of one component record.
 *
 * <p>Every successful mutation advances this by one. An update that presents a different value is
 * refused as stale rather than applied over a newer write, which is what "stale versions fail
 * safely" requires. Zero is refused so an uninitialised field cannot pass for a real revision.
 *
 * @param value the revision, positive, starting at one on register
 */
public record ComponentRevision(long value) {

    public ComponentRevision {
        if (value <= 0L) {
            throw new IllegalArgumentException("component revision must be positive, got " + value);
        }
    }

    /**
     * The following revision.
     *
     * @return this revision plus one
     */
    public ComponentRevision next() {
        return new ComponentRevision(Math.addExact(value, 1L));
    }

    @Override
    public String toString() {
        return "rev#" + value;
    }
}

// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.model;

/** Illustrative monotonic version stamp for one replicated aggregate. */
public record StateVersion(long aggregateId, long version) implements Comparable<StateVersion> {

    @Override
    public int compareTo(StateVersion other) {
        return Long.compare(version, other.version);
    }
}

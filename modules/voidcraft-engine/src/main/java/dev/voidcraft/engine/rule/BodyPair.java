package dev.voidcraft.engine.rule;

import dev.voidcraft.engine.body.BodyId;

/** Two bodies, the lower number first, so that a pair is the same whichever body was named first. */
public record BodyPair(BodyId first, BodyId second) implements Comparable<BodyPair> {

    public BodyPair {
        if (first.compareTo(second) >= 0) {
            throw new IllegalArgumentException("a pair is two bodies, the lower number first: " + first + ", "
                    + second);
        }
    }

    public static BodyPair of(BodyId one, BodyId other) {
        return one.compareTo(other) < 0 ? new BodyPair(one, other) : new BodyPair(other, one);
    }

    @Override
    public int compareTo(BodyPair other) {
        int byFirst = first.compareTo(other.first);
        return byFirst != 0 ? byFirst : second.compareTo(other.second);
    }
}

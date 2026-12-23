package dev.voidcraft.engine.lab;

import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/**
 * Two bodies that are meant to hit each other, or one that is meant to hit the ground.
 *
 * @param first  the name of the body that comes along the line of flight
 * @param second the name of the body it meets, or empty for the ground
 * @param along  the line of flight, from the first to the second, one metre long
 */
public record Meeting(String first, Optional<String> second, WorldVector along) {

    public Meeting {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        if (Math.abs(along.length() - 1.0) > 1e-9) {
            throw new IllegalArgumentException("a line of flight is one metre long, got " + along.length());
        }
    }

    /** The same meeting told from the other side. */
    Meeting swapped() {
        return second.map(other -> new Meeting(other, Optional.of(first), along.scaled(-1.0))).orElse(this);
    }

    @Override
    public String toString() {
        return first + " into " + second.orElse("the ground");
    }
}

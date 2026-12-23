package dev.voidcraft.engine.contact;

import dev.voidcraft.engine.body.BodyId;
import java.util.Objects;
import java.util.Optional;

/**
 * One contact: two bodies, or a body and the ground, from first touch until they are apart.
 *
 * @param first  the body with the lower number
 * @param second the other body, or empty for the ground
 * @param number counts the contacts these two have had, from 1
 */
public record ContactId(BodyId first, Optional<BodyId> second, int number) {

    public ContactId {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        if (second.isPresent() && first.compareTo(second.get()) >= 0) {
            throw new IllegalArgumentException("the lower number goes first: " + first + ", " + second.get());
        }
    }
}

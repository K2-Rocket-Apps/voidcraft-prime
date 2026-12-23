package dev.voidcraft.engine.body;

import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * The part of a body's speed that came from another body's contact, and from whom. Only her speed less this is her own,
 * so a stranger cannot push a protected ship into a cliff and have it count as her flying there.
 */
public record GivenSpeed(BodyId from, WorldVector velocity) {

    public GivenSpeed {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(velocity, "velocity");
    }
}

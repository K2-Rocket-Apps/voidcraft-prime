package dev.voidcraft.engine.body;

import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/**
 * How much contacts with one other body changed a body's speed and spin in one step, apart from weight, engines, air
 * and beams. The crew aboard are moved by this.
 *
 * @param other the other body, or empty for the ground
 */
public record ContactSpeedChange(Optional<BodyId> other, WorldVector velocity, WorldVector spin) {

    public ContactSpeedChange {
        Objects.requireNonNull(other, "other");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(spin, "spin");
    }
}

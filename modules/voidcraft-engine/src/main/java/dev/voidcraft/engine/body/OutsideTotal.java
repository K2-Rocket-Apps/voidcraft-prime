package dev.voidcraft.engine.body;

import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * What one outside force gave a body in one step.
 *
 * @param force    the name of the force
 * @param impulse  newton seconds
 * @param turning  newton metre seconds about the centre of mass
 * @param joules   the work it did on the body; below zero when it took energy out
 */
public record OutsideTotal(String force, WorldVector impulse, WorldVector turning, double joules) {

    public OutsideTotal {
        Objects.requireNonNull(force, "force");
        Objects.requireNonNull(impulse, "impulse");
        Objects.requireNonNull(turning, "turning");
    }
}

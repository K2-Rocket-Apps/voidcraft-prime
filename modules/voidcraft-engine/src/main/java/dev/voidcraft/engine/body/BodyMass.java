package dev.voidcraft.engine.body;

import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;

/**
 * What a body weighs, where its centre of mass is, and how hard it is to turn about that centre, in its own axes. It is
 * the sum of the cells that are left and the loads it carries.
 */
public record BodyMass(double kilograms, ModelPoint centre, InertiaTensor inertia) {

    public BodyMass {
        Objects.requireNonNull(centre, "centre");
        Objects.requireNonNull(inertia, "inertia");
        if (!Double.isFinite(kilograms) || kilograms <= 0.0) {
            throw new IllegalArgumentException("a body needs a weight above zero, got " + kilograms);
        }
    }
}

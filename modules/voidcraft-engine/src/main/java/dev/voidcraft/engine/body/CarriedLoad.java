package dev.voidcraft.engine.body;

import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;

/**
 * Something a body carries that is not a cell: cargo in a hold, air in a room, a docked shuttle. It counts in the
 * body's weight, centre and inertia, and changing it wakes the body.
 *
 * @param id      the caller's name for it
 * @param centre  where its own centre of mass is, in the body's axes
 * @param inertia about its own centre, in the body's axes
 */
public record CarriedLoad(String id, double kilograms, ModelPoint centre, InertiaTensor inertia) {

    public CarriedLoad {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(centre, "centre");
        Objects.requireNonNull(inertia, "inertia");
        if (!Double.isFinite(kilograms) || kilograms < 0.0) {
            throw new IllegalArgumentException("load " + id + " cannot weigh " + kilograms);
        }
    }
}

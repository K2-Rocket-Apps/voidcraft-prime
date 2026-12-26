package dev.voidcraft.domain.gravity;

import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * Which ship carries somebody, and where on her they stand.
 *
 * @param ship the ship's engine id
 * @param feet their feet in her frame, as the server last accepted them, empty when it does not know. Their world
 *     position is no substitute under way: it is hers of an earlier moment of the tick, metres behind at speed
 */
public record CrewFooting(long ship, Optional<ModelPoint> feet) {

    public CrewFooting {
        Objects.requireNonNull(feet, "feet");
    }
}

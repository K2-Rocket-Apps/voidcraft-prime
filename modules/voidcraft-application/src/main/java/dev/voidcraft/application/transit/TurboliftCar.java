package dev.voidcraft.application.transit;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.transit.TurboliftStop;
import java.util.List;
import java.util.Objects;

/**
 * What a turbolift car at one pad offers: which ship it is on, which stop it is, and every stop it
 * can go to (Issue #281).
 *
 * @param ship the ship the pad belongs to
 * @param here the pad the car is at
 * @param stops every stop, {@code here} included, in deck order
 */
public record TurboliftCar(ShipHandle ship, TurboliftStop here, List<TurboliftStop> stops) {

    public TurboliftCar {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(here, "here");
        stops = List.copyOf(stops);
        if (!stops.contains(here)) {
            throw new IllegalArgumentException("a car always lists the stop it is at");
        }
    }
}

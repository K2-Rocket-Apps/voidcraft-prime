package dev.voidcraft.model.sensor;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * One installed sensor array, resolved against the physical state that decides whether it works.
 *
 * <p>The physical facts arrive already read — health, power, operating state — rather than as
 * ports this record could call, because {@link SensorSuiteMath} is pure arithmetic and has to stay
 * that way to be worth testing. Resolving them is the domain layer's job, and doing it once per
 * sweep rather than once per candidate is what keeps the scanner's cost proportional to arrays
 * rather than to arrays times contacts.
 *
 * @param ship the hull the array is installed on
 * @param key the array's stable component identity
 * @param placement where the array sits and which way it looks, in ship-local space
 * @param tuning the array's configured capability
 * @param state the array's mode, heat, and revisit countdown
 * @param healthPermille remaining integrity as a fraction of maximum, 0 to 1000
 * @param powered whether the power network is currently serving this array
 * @param operatingState whether the component itself can function
 */
public record SensorContribution(
        ShipKey ship,
        ComponentKey key,
        ComponentPlacement placement,
        SensorArrayTuning tuning,
        SensorArrayState state,
        int healthPermille,
        boolean powered,
        ComponentOperatingState operatingState) {

    public SensorContribution {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(placement, "placement");
        Objects.requireNonNull(tuning, "tuning");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(operatingState, "operatingState");
        if (healthPermille < 0 || healthPermille > 1000) {
            throw new IllegalArgumentException(
                    "health must be 0..1000 permille, got " + healthPermille);
        }
    }
}

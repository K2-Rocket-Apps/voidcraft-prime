package dev.voidcraft.domain.drone;

import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * Fleet Battle hard-disable (spec section 13): while a match holds a ship, her drones never launch, never repair,
 * never service and never fabricate. The answer is the match registry's own, read at every dispatch and every action,
 * so it can never disagree with the match rules for crew repair.
 */
public final class DroneFleetBattleLock {

    /** Shown on every drone control of a locked ship. */
    public static final String BANNER = "DISABLED \u2014 FLEET BATTLE";

    private final MatchSides sides;

    public DroneFleetBattleLock(MatchSides sides) {
        this.sides = Objects.requireNonNull(sides, "sides");
    }

    /**
     * @param ship a carrier
     * @return whether a match holds her now
     */
    public boolean locked(ShipKey ship) {
        return sides.sideOf(Objects.requireNonNull(ship, "ship")).isPresent();
    }
}

package dev.voidcraft.domain.drone;

import dev.voidcraft.domain.repair.RepairAccessPort;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.repair.RepairFaultCode;
import java.util.Objects;
import java.util.Optional;

/**
 * Admits drone actors to {@code RepairSystem} (spec section 4.1), in the same access chain as players and scenario
 * crew. A drone is judged by the drone rules and then by the ship rule behind it; it is never handed to the player
 * port (it has no body to hold a tool or stand in reach), and nothing it is refused by is bypassed:
 *
 * <ul>
 *   <li>a drone repairs only its own carrier (ownership): another ship's task is {@code ACTOR_UNAUTHORIZED};</li>
 *   <li>a match ship is locked (Fleet Battle): {@code DRONE_FLEET_BATTLE_DISABLED};</li>
 *   <li>the grade rule (LIGHT ⊂ STANDARD ⊂ CAPITAL): {@code GRADE_TOO_LOW};</li>
 *   <li>the drone must be on station and working that task: {@code OUT_OF_RANGE} / {@code INTERRUPTED};</li>
 *   <li>then {@code shipRule}, the match and survival-ownership answer for the ship itself.</li>
 * </ul>
 *
 * <p>An actor in the drone key range the server does not know is refused outright.
 */
public final class DroneActorRoster {

    private final RepairDroneSystem drones;

    public DroneActorRoster(RepairDroneSystem drones) {
        this.drones = Objects.requireNonNull(drones, "drones");
    }

    /**
     * @param shipRule the ship-level rule a drone's work must also pass (match and ownership denial)
     * @param next the port every non-drone actor is judged by, unchanged
     * @return the combined port
     */
    public RepairAccessPort accessBefore(RepairAccessPort shipRule, RepairAccessPort next) {
        Objects.requireNonNull(shipRule, "shipRule");
        Objects.requireNonNull(next, "next");
        return (action, task) -> {
            Optional<DroneId> drone = DroneId.ofActor(action.actor());
            if (drone.isEmpty()) {
                return next.validate(action, task);
            }
            if (!drones.knows(drone.get())) {
                return Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED);
            }
            Optional<RepairFaultCode> own = drones.validate(drone.get(), action, task);
            return own.isPresent() ? own : shipRule.validate(action, task);
        };
    }
}

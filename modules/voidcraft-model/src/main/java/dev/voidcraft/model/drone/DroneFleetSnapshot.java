package dev.voidcraft.model.drone;

import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;

/**
 * One ship's whole drone fit-out as saved: settings, the bay material locker, bays and drones.
 *
 * @param ship the carrier
 * @param behavior dispatch settings
 * @param locker the bay material locker, one entry per type
 * @param lockerCapacity the most items the locker holds (spec section 8)
 * @param bays every bay
 * @param drones every drone, destroyed ones included until a fabrication replaces them
 * @param nextActionSequence the next repair action sequence its drones will use
 */
public record DroneFleetSnapshot(
        ShipKey ship,
        DroneBehavior behavior,
        List<RepairMaterial> locker,
        int lockerCapacity,
        List<DroneBaySnapshot> bays,
        List<DroneSnapshot> drones,
        long nextActionSequence) {

    /** The most bays one ship may carry (Bastion has six). */
    public static final int MAX_BAYS = 8;

    public DroneFleetSnapshot {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(behavior, "behavior");
        locker = List.copyOf(locker);
        bays = List.copyOf(bays);
        drones = List.copyOf(drones);
        if (bays.size() > MAX_BAYS || drones.size() > MAX_BAYS) {
            throw new IllegalArgumentException("at most " + MAX_BAYS + " bays and drones per ship");
        }
        int held = locker.stream().mapToInt(RepairMaterial::count).sum();
        if (lockerCapacity < 0 || held > lockerCapacity) {
            throw new IllegalArgumentException("locker over capacity");
        }
        if (nextActionSequence < 1) {
            throw new IllegalArgumentException("action sequence must be positive");
        }
    }
}

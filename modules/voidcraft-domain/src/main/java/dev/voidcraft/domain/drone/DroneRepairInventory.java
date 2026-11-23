package dev.voidcraft.domain.drone;

import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairToolId;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A drone's hold behind {@link RepairInventoryPort} (spec section 10). A reservation moves a whole recipe from the hold
 * into the drone's escrow or nothing at all; consume spends it once; refund returns it to the hold once. Drones carry
 * their class's tools built in, so the tool is not a separate item. Every other actor goes to {@code next} unchanged.
 */
public final class DroneRepairInventory {

    private final RepairDroneSystem drones;

    public DroneRepairInventory(RepairDroneSystem drones) {
        this.drones = Objects.requireNonNull(drones, "drones");
    }

    /**
     * @param next the inventory of every non-drone actor
     * @return the combined port
     */
    public RepairInventoryPort inventoryBefore(RepairInventoryPort next) {
        Objects.requireNonNull(next, "next");
        return new RepairInventoryPort() {
            @Override
            public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool, RepairMaterial m) {
                return reserve(action, tool, List.of(m));
            }

            @Override
            public Optional<RepairReservation> reserve(
                    RepairActionKey action, RepairToolId tool, List<RepairMaterial> materials) {
                Optional<DroneId> drone = DroneId.ofActor(action.actor());
                if (drone.isEmpty()) {
                    return next.reserve(action, tool, materials);
                }
                return drones.reserve(drone.get(), action, materials)
                        ? Optional.of(new RepairReservation(action)) : Optional.empty();
            }

            @Override
            public void consume(RepairReservation reservation) {
                if (DroneId.ofActor(reservation.action().actor()).isPresent()) {
                    drones.consume(reservation.action());
                } else {
                    next.consume(reservation);
                }
            }

            @Override
            public void refund(RepairReservation reservation) {
                if (DroneId.ofActor(reservation.action().actor()).isPresent()) {
                    drones.refundEscrow(reservation.action());
                } else {
                    next.refund(reservation);
                }
            }
        };
    }
}

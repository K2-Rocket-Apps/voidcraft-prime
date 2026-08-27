package dev.voidcraft.domain.repair;

import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairToolId;
import java.util.Optional;

/**
 * Authoritative inventory escrow for repair materials.
 *
 * <p>{@link #reserve} removes the declared material exactly once for an action identity and holds
 * it outside the mutable player inventory. A reservation must therefore make {@link #consume}
 * infallible and let {@link #refund} restore the exact same material once. This prevents a block
 * commit succeeding after an inventory race and gives retries one immutable outcome.
 */
public interface RepairInventoryPort {

    /** Reserves a tool-validated material cost, or refuses without moving inventory. */
    Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool, RepairMaterial material);

    /** Finalizes a reservation after the physical commit. Must be idempotent. */
    void consume(RepairReservation reservation);

    /** Returns an unconsumed reservation after interruption or a refused commit. */
    void refund(RepairReservation reservation);
}

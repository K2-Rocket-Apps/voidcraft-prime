package dev.voidcraft.domain.repair;

import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairToolId;
import java.util.List;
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

    /**
     * Reserves every material of a recipe for one action, all or nothing (design spec section 9).
     *
     * <p>A single-material list is exactly {@link #reserve(RepairActionKey, RepairToolId, RepairMaterial)}. A port
     * that holds several material kinds overrides this to take them together; the default refuses a longer list
     * rather than take part of it, so a port that was never taught several kinds can never half-spend a recipe.
     *
     * @param materials the recipe's materials, primary first
     * @return the reservation covering all of them, or empty without moving inventory
     */
    default Optional<RepairReservation> reserve(
            RepairActionKey action, RepairToolId tool, List<RepairMaterial> materials) {
        if (materials.size() == 1) {
            return reserve(action, tool, materials.get(0));
        }
        return Optional.empty();
    }

    /** Finalizes a reservation after the physical commit. Must be idempotent. */
    void consume(RepairReservation reservation);

    /** Returns an unconsumed reservation after interruption or a refused commit. */
    void refund(RepairReservation reservation);
}

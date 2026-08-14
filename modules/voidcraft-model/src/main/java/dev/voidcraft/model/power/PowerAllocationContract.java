package dev.voidcraft.model.power;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * Allocation and conservation surface Issue #16 implements.
 *
 * <p>This issue specifies the contract and exposes declared aggregates from topology. It does not
 * allocate, shed, or integrate heat. A production solver must refuse to run against a view whose
 * ownership is invalid, that is dirty, or whose topology version is older than the last committed
 * structural tick. Network ids are per-ship; lookups always name the ship.
 */
public interface PowerAllocationContract {

    /**
     * Declared generation capacity of one published network on one ship.
     *
     * @param ship the ship that owns the network
     * @param network the network
     * @return empty when the network is absent from that ship's published view
     */
    Optional<Integer> declaredGeneration(ShipKey ship, PowerNetworkId network);

    /**
     * Declared storage capacity of one published network on one ship.
     *
     * @param ship the ship that owns the network
     * @param network the network
     * @return empty when the network is absent
     */
    Optional<Integer> declaredStorage(ShipKey ship, PowerNetworkId network);

    /**
     * Declared consumer demand of one published network on one ship.
     *
     * @param ship the ship that owns the network
     * @param network the network
     * @return empty when the network is absent
     */
    Optional<Integer> declaredDemand(ShipKey ship, PowerNetworkId network);

    /**
     * Why a node is not in a conducting network on this ship.
     *
     * @param ship the ship
     * @param node the node
     * @return empty when the node conducts in the published view
     */
    Optional<PowerIsolationCause> isolationCause(ShipKey ship, PowerNodeId node);

    /**
     * The conservation identity Issue #16 must maintain per network per tick.
     *
     * @return the named identity, never a computed flow
     */
    default String conservationIdentity() {
        return "generation + storageDischarge"
                + " == consumption + storageCharge + unused + isolated";
    }

    /**
     * Whether a solver may run against this view.
     *
     * @param view the published topology
     * @return false when ownership is invalid or the live graph is ahead of the view
     */
    static boolean solvable(PowerPublishedView view) {
        Objects.requireNonNull(view, "view");
        return view.ownershipValid() && !view.dirty();
    }
}

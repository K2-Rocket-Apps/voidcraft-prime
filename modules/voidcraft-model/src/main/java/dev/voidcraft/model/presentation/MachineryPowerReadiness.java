package dev.voidcraft.model.presentation;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerNetworkFlow;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeContribution;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.ship.ShipKey;

/** Constant-time reads of immutable P5 views; no topology or client state is consulted. */
public final class MachineryPowerReadiness {

    private MachineryPowerReadiness() {
    }

    /** An idle attached load is available only if the allocation explicitly says it could be fed. */
    public static boolean available(
            ShipKey ship, ComponentKey key, PowerPublishedView published, PowerAllocationView allocated) {
        if (published == null || allocated == null || !ship.equals(published.ship())
                || !ship.equals(allocated.ship()) || published.dirty() || !published.ownershipValid()
                || !allocated.solvable() || published.topologyVersion() != allocated.topologyVersion()) {
            return false;
        }
        PowerConsumerShare attached = allocated.attached().get(key);
        if (attached != null) {
            return attached.fraction() > 0;
        }
        PowerNodeId node = PowerNodeId.ofComponent(key);
        PowerConsumerShare consumer = allocated.consumers().get(node);
        if (consumer != null) {
            return consumer.fraction() > 0;
        }
        PowerNodeContribution contribution = published.contributions().get(node);
        PowerNetworkId network = published.networkOf().get(node);
        PowerNetworkFlow flow = network == null ? null : allocated.flows().get(network);
        if (contribution == null || flow == null) {
            return false;
        }
        if (contribution.role() == PowerNodeRole.STORAGE && allocated.storedEnergy().getOrDefault(node, 0) > 0) {
            return true;
        }
        return flow.generation() > 0 || flow.storageDischarge() > 0;
    }
}

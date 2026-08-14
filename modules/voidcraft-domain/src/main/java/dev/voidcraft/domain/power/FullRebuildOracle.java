package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerNodeId;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Offline full reconstruction. Tests may use it as the oracle; production must not run it every
 * tick. Every mutation dirties every conducting node.
 */
public final class FullRebuildOracle extends AbstractConnectivityEngine {

    public FullRebuildOracle() {
        super("full-rebuild-oracle");
    }

    @Override
    LinkedHashSet<PowerNodeId> seedsFor(List<PowerGraphMutation> mutations) {
        return allConductingNodes();
    }
}

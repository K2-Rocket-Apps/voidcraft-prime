package dev.voidcraft.domain.computer;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import java.util.Set;

/** Registers the discovery rule for a placed computer core (ADR-0136 D2). */
public final class ComputerCoreDiscoveryRules {

    /** A core has no facing. */
    public static final ModelVector UP = new ModelVector(0, 1, 0);

    /** It is a power load, so the power view depends on it. */
    private static final Set<InvalidationTopic> TOPICS = Set.of(InvalidationTopic.POWER_TOPOLOGY);

    private ComputerCoreDiscoveryRules() {
    }

    /**
     * Adds the core rule to a shared discovery catalog.
     *
     * @param catalog the physical component catalog
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        GradedBlocks.register(catalog, ComputerCoreTypes.CORE_BLOCK, ComputerCoreTypes.GRADES,
                ComputerCoreTypes.CORE, TOPICS,
                (sample, grade) -> Optional.of(new DiscoveredComponent(
                        ComputerCoreTypes.CORE,
                        new ComponentPlacement(sample.cell(), UP),
                        grade.freshHealth(),
                        ComponentOperatingState.OPERATIONAL,
                        Optional.empty(),
                        grade)));
    }
}

package dev.voidcraft.domain.hullfield;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import java.util.Set;

/**
 * How a placed hull field emitter or cloaking device becomes a component (ADR-0148), in the pattern every
 * non-directional machine uses (the gravity generator, ADR-0079): any facing, the component's axis is up, its health
 * is its class's fresh health, and it joins the power allocator by face adjacency.
 *
 * <p><b>Invalidates</b> {@link InvalidationTopic#POWER_TOPOLOGY}, because both are loads joined to a network by
 * placement, and {@link InvalidationTopic#COMPONENT_INDEX}, because {@code HullFieldSystem} finds them by capability.
 */
public final class HullFieldDiscoveryRules {

    /** The axis both components are authored with: they radiate, they do not point. */
    public static final ModelVector UP = new ModelVector(0, 1, 0);

    private static final Set<InvalidationTopic> TOPICS =
            Set.of(InvalidationTopic.POWER_TOPOLOGY, InvalidationTopic.COMPONENT_INDEX);

    private HullFieldDiscoveryRules() {
    }

    /**
     * Registers the emitter's and the device's rules.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        GradedBlocks.register(catalog, HullFieldTypes.EMITTER_BLOCK, HullFieldTypes.GRADES, HullFieldTypes.EMITTER,
                TOPICS, (sample, grade) -> Optional.of(new DiscoveredComponent(
                        HullFieldTypes.EMITTER,
                        new ComponentPlacement(sample.cell(), UP),
                        grade.freshHealth(),
                        ComponentOperatingState.OPERATIONAL,
                        Optional.empty(),
                        grade)));
        GradedBlocks.register(catalog, CloakingDeviceTypes.DEVICE_BLOCK, CloakingDeviceTypes.GRADES,
                CloakingDeviceTypes.DEVICE, TOPICS, (sample, grade) -> Optional.of(new DiscoveredComponent(
                        CloakingDeviceTypes.DEVICE,
                        new ComponentPlacement(sample.cell(), UP),
                        grade.freshHealth(),
                        ComponentOperatingState.OPERATIONAL,
                        Optional.empty(),
                        grade)));
    }
}

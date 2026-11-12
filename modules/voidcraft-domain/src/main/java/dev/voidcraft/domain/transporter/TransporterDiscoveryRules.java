package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import java.util.Set;

/**
 * How placed transporter blocks become components (ADR-0152 D1, plan section 5).
 *
 * <ul>
 *   <li>A core and a buffer face a horizontal direction (their front); a block with no facing authors nothing, as a
 *       sensor array does, rather than guessing one.
 *   <li>A pad has no facing: its axis is up.
 *   <li>An emitter must face down, over its pad; any other facing authors nothing.
 * </ul>
 *
 * <p><b>Invalidates</b> {@link InvalidationTopic#POWER_TOPOLOGY} (cores and buffers are loads) and {@link
 * InvalidationTopic#COMPONENT_INDEX} (installations are bound from the capability index).
 */
public final class TransporterDiscoveryRules {

    /** A pad's axis. */
    public static final ModelVector UP = new ModelVector(0, 1, 0);

    private static final Set<InvalidationTopic> TOPICS =
            Set.of(InvalidationTopic.POWER_TOPOLOGY, InvalidationTopic.COMPONENT_INDEX);

    private TransporterDiscoveryRules() {
    }

    /**
     * Registers the transporter blocks' rules.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        GradedBlocks.register(catalog, TransporterTypes.CORE_BLOCK, TransporterTypes.CORE_GRADES,
                TransporterTypes.CORE, TOPICS, (sample, grade) -> horizontal(sample, TransporterTypes.CORE, grade));
        GradedBlocks.register(catalog, TransporterTypes.BUFFER_BLOCK, TransporterTypes.BUFFER_GRADES,
                TransporterTypes.PATTERN_BUFFER, TOPICS,
                (sample, grade) -> horizontal(sample, TransporterTypes.PATTERN_BUFFER, grade));
        GradedBlocks.register(catalog, TransporterTypes.PAD_BLOCK, TransporterTypes.OPTIC_GRADES,
                TransporterTypes.PAD, TOPICS, (sample, grade) -> Optional.of(component(TransporterTypes.PAD,
                        new ComponentPlacement(sample.cell(), UP), grade)));
        // Wall-mounted (plan section 5.8): its front looks into the room it protects.
        GradedBlocks.register(catalog, TransporterTypes.INHIBITOR_BLOCK, TransporterTypes.INHIBITOR_GRADES,
                TransporterTypes.INHIBITOR, TOPICS,
                (sample, grade) -> horizontal(sample, TransporterTypes.INHIBITOR, grade));
        GradedBlocks.register(catalog, TransporterTypes.PROJECTOR_BLOCK, TransporterTypes.PROJECTOR_GRADES,
                TransporterTypes.PROJECTOR, TOPICS,
                (sample, grade) -> horizontal(sample, TransporterTypes.PROJECTOR, grade));
        // Plan section 5.9: a tripod set on any floor, turned any horizontal way.
        GradedBlocks.register(catalog, TransporterTypes.BEACON_BLOCK, TransporterTypes.OPTIC_GRADES,
                TransporterTypes.BEACON, TOPICS,
                (sample, grade) -> horizontal(sample, TransporterTypes.BEACON, grade));
        GradedBlocks.register(catalog, TransporterTypes.BRIG_RECEIVER_BLOCK, TransporterTypes.OPTIC_GRADES,
                TransporterTypes.BRIG_RECEIVER, TOPICS, (sample, grade) -> Optional.of(component(
                        TransporterTypes.BRIG_RECEIVER, new ComponentPlacement(sample.cell(), UP), grade)));
        GradedBlocks.register(catalog, TransporterTypes.EMITTER_BLOCK, TransporterTypes.OPTIC_GRADES,
                TransporterTypes.EMITTER, TOPICS, (sample, grade) -> sample.facing()
                        .filter(facing -> facing == BlockFacing.DOWN)
                        .map(facing -> component(TransporterTypes.EMITTER,
                                new ComponentPlacement(sample.cell(), BlockFacingAxes.shipLocalAxis(facing)), grade)));
    }

    private static Optional<DiscoveredComponent> horizontal(BlockSample sample, ComponentTypeId type,
            ComponentGrade grade) {
        return sample.facing()
                .filter(facing -> facing != BlockFacing.UP && facing != BlockFacing.DOWN)
                .map(facing -> component(type,
                        new ComponentPlacement(sample.cell(), BlockFacingAxes.shipLocalAxis(facing)), grade));
    }

    private static DiscoveredComponent component(ComponentTypeId type, ComponentPlacement placement,
            ComponentGrade grade) {
        return new DiscoveredComponent(type, placement, grade.freshHealth(), ComponentOperatingState.OPERATIONAL,
                Optional.empty(), grade);
    }
}

package dev.voidcraft.domain.tractor;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import java.util.Optional;
import java.util.Set;

/**
 * How a placed {@code voidcraft:tractor_emitter} block becomes the tractor emitter component
 * {@code TractorSystem} can power, aim and latch (ADR-0072, issue #274), following the placed-weapon
 * pattern of ADR-0049 D1.
 *
 * <p><b>The block's facing is the beam axis.</b> {@link BlockFacingAxes#shipLocalAxis} is the named
 * block-facing to ship-local conversion boundary, taken un-negated as a weapon mount's is: a
 * thruster's facing is where its exhaust leaves and the force is the opposite, but an emitter's
 * facing is literally where the beam goes — a boresight engage grabs the first foreign hull down this
 * axis, and a designated one must aim within its engage cone. {@link #beamAxisOf} is that one-line
 * decision, public and tested, so no second copy can disagree with it.
 *
 * <p><b>A sample with no facing is refused</b>, as every directional discovery rule refuses one: an
 * emitter with no axis has nothing to aim along. Rotating the block is a re-placement discovery
 * notices, and the component's axis is re-authored from the new facing; breaking it removes exactly
 * this component, and {@code TractorSystem} ends its link as {@code EMITTER_DESTROYED}.
 *
 * <p><b>Invalidates</b> {@link InvalidationTopic#POWER_TOPOLOGY}, because the emitter joins the power
 * allocator by face adjacency (ADR-0016 D5) exactly as a weapon mount does, and
 * {@link InvalidationTopic#COMPONENT_INDEX}, because {@code TractorSystem} finds emitters by capability
 * query and caches no per-ship set of its own.
 *
 * <p><b>Classes</b> (ADR-0070, ADR-0081 D1): {@code tractor_emitter_light}, {@code tractor_emitter} and
 * {@code tractor_emitter_capital} each author the same {@link TractorTypes#EMITTER} component, in the
 * grade its block id names, at that grade's fresh health, through {@link GradedBlocks#register}; the
 * tuning the system runs it at is {@code TractorTypes.tuningOf(record)}.
 */
public final class TractorDiscoveryRules {

    /** Structural hit points every freshly placed standard emitter starts with. */
    public static final ComponentHealth DEFAULT_HEALTH = new ComponentHealth(100, 100);

    private static final Set<InvalidationTopic> TOPICS =
            Set.of(InvalidationTopic.POWER_TOPOLOGY, InvalidationTopic.COMPONENT_INDEX);

    private TractorDiscoveryRules() {
    }

    /**
     * Registers the emitter block's rule.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        GradedBlocks.register(catalog, TractorTypes.EMITTER_BLOCK, TractorTypes.GRADES, TractorTypes.EMITTER, TOPICS,
                TractorDiscoveryRules::discover);
    }

    /**
     * The ship-local axis a beam from an emitter placed this way leaves along.
     *
     * @param facing the way the placed block points
     * @return the unit ship-local beam axis
     */
    public static ModelVector beamAxisOf(BlockFacing facing) {
        return BlockFacingAxes.shipLocalAxis(facing);
    }

    /**
     * Whether a block type is the one this class registers.
     *
     * @param block the block type
     * @return true when placing it authors a tractor emitter, in any class
     */
    public static boolean isEmitterBlock(BlockTypeId block) {
        return GradedBlocks.isVariantOf(block, TractorTypes.EMITTER_BLOCK, TractorTypes.GRADES);
    }

    private static Optional<DiscoveredComponent> discover(BlockSample sample, ComponentGrade grade) {
        Optional<BlockFacing> facing = sample.facing();
        if (facing.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new DiscoveredComponent(
                TractorTypes.EMITTER,
                new ComponentPlacement(sample.cell(), beamAxisOf(facing.orElseThrow())),
                grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(TractorEmitterExtension.initial(TractorTypes.EMITTER)),
                grade));
    }
}

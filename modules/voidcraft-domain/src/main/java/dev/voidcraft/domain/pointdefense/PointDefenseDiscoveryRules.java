package dev.voidcraft.domain.pointdefense;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import java.util.Set;

/**
 * How a placed point-defense mount block becomes the component {@code PointDefenseSystem} can
 * engage incoming projectiles from.
 *
 * <p>ADR-0010 D1's later-issue-registers-its-own-rule pattern, exactly as {@code
 * WeaponDiscoveryRules}/{@code LauncherDiscoveryRules} are for the other four mount types. A
 * point-defense mount is oriented: {@code PointDefenseSystem.engageMount} reads {@code
 * record.placement().forwardInWorld(frame)} as the axis its {@code fieldOfFireMilliDegrees} cone
 * is centred on (ADR-0036's Consequences section), so — like a launcher or weapon mount — an
 * unoriented mount would have no field of fire to engage anything within, and this rule refuses a
 * sample with no facing for the same reason {@code ThrusterDiscoveryRules} refuses one.
 */
public final class PointDefenseDiscoveryRules {

    /** Structural hit points every freshly placed mount starts with. */
    public static final ComponentHealth DEFAULT_HEALTH = ComponentGrade.STANDARD.freshHealth();

    /**
     * What a placed or broken mount invalidates. See {@code WeaponDiscoveryRules}' own note:
     * {@link InvalidationTopic#POWER_TOPOLOGY} for ADR-0036 D4's adjacency-attached demand, {@link
     * InvalidationTopic#COMPONENT_INDEX} because {@code PointDefenseSystem} reads mounts fresh by
     * capability query every tick rather than caching a per-ship set.
     */
    private static final Set<InvalidationTopic> TOPICS =
            Set.of(InvalidationTopic.POWER_TOPOLOGY, InvalidationTopic.COMPONENT_INDEX);

    private PointDefenseDiscoveryRules() {
    }

    /**
     * Registers the mount block rule into a discovery catalog.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        GradedBlocks.register(
                catalog,
                PointDefenseTypes.MOUNT_BLOCK,
                PointDefenseTypes.GRADES,
                PointDefenseTypes.MOUNT,
                TOPICS,
                PointDefenseDiscoveryRules::discover);
    }

    /**
     * The ship-local direction a mount placed this way engages along the centre of. Not negated,
     * for the same reason {@code WeaponDiscoveryRules.forwardAxisOf} is not: the facing is the
     * field-of-fire axis directly.
     *
     * @param mountFacing the way the placed block points
     * @return the unit ship-local forward axis
     */
    public static ModelVector forwardAxisOf(BlockFacing mountFacing) {
        return BlockFacingAxes.shipLocalAxis(mountFacing);
    }

    /**
     * The extension a freshly placed mount starts with.
     *
     * @return the payload a rule would author
     */
    public static PointDefenseExtension defaultExtension() {
        return new PointDefenseExtension(PointDefenseTypes.MOUNT, PointDefenseState.initial());
    }

    private static Optional<DiscoveredComponent> discover(BlockSample sample, ComponentGrade grade) {
        Optional<BlockFacing> facing = sample.facing();
        if (facing.isEmpty()) {
            return Optional.empty();
        }
        ModelVector forward = forwardAxisOf(facing.orElseThrow());
        return Optional.of(new DiscoveredComponent(
                PointDefenseTypes.MOUNT,
                new ComponentPlacement(sample.cell(), forward),
                grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(defaultExtension()),
                grade));
    }

    /**
     * Whether a block type is the one this class registers.
     *
     * @param block the block type
     * @return true when placing it authors a point-defense mount
     */
    public static boolean isPointDefenseBlock(BlockTypeId block) {
        return GradedBlocks.isVariantOf(block, PointDefenseTypes.MOUNT_BLOCK, PointDefenseTypes.GRADES);
    }
}

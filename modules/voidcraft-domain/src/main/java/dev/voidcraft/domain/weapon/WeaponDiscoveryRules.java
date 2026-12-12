package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentDiscoveryRule;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import java.util.Optional;
import java.util.Set;

/**
 * How a placed beam or spinal mount block becomes the weapon component {@code WeaponSystem} can
 * draw power for, heat, and fire.
 *
 * <p>ADR-0010 D1 left the discovery catalog empty on purpose and said "a later gameplay issue
 * registers its block rule together with the real type it implements". Issues #130/#131 were that
 * issue for propulsion and shields; this is that issue for the two mount types {@link WeaponTypes}
 * already registers. Until it existed, every weapon in the repository came from
 * {@code /voidcraftdev fixture install}, so a player could not arm a ship at all.
 *
 * <p><b>Orientation is the substance of this class, exactly as it is for
 * {@code ThrusterDiscoveryRules}.</b> {@link BlockFacingAxes} is the named block-facing to
 * ship-local conversion boundary this issue is required to reuse, not reimplement. Unlike a
 * thruster, a weapon's forward axis is not negated: a nozzle's facing is where exhaust leaves and
 * the force is the opposite, but a mount's facing is literally the direction the barrel is aimed —
 * {@link WeaponKind#SPINAL}'s own javadoc says a spinal weapon "must fire along the mount's placed
 * forward axis exactly", so authoring the opposed axis would point every spinal mount's forced aim
 * backwards. {@link #forwardAxisOf} is that one-line decision, public and tested for the same
 * reason {@code ThrusterDiscoveryRules.thrustAxisOf} is: a second, disagreeing copy is how half a
 * broadside ends up aimed astern.
 *
 * <p><b>A sample with no facing is refused,</b> mirroring {@code ThrusterDiscoveryRules}: a weapon
 * without a forward axis is not a weapon a beam turret can aim within its arc tolerance or a spinal
 * mount can fire along at all, and {@link ComponentDiscoveryRule} admits exactly this refusal.
 *
 * <p><b>Spinal extent (ADR-0028, confirmed against the merged code):</b> there is no multi-block
 * "run" concept anywhere in {@code WeaponTuning}, {@code WeaponRaycast}, or {@code WeaponSystem}. A
 * spinal mount is a single-cell component exactly like a beam mount — its only distinguishing state
 * is {@link WeaponKind#SPINAL} and the zero {@code arcToleranceMilliDegrees} {@code
 * WeaponTuning.spinalDefaults()} already carries, which forces {@code WeaponSystem.requestFire} to
 * refuse any aim direction that is not exactly the mount's placed forward axis. This class therefore
 * registers both types off the same block/discovery shape, differing only in which {@link
 * WeaponKind} and frequency default the rule authors, the same way {@code ThrusterDiscoveryRules}
 * registers two actuator types off one shared {@link #discover} function.
 */
public final class WeaponDiscoveryRules {

    /**
     * The frequency every freshly placed mount fires at, in the shared shield frequency range
     * ({@link ShieldFrequencyTuning#MIN_FREQUENCY_DECI_GHZ}..{@link
     * ShieldFrequencyTuning#MAX_FREQUENCY_DECI_GHZ}).
     *
     * <p>Uniform, and deliberately so, per the issue's "uniform default ratings, stated explicitly,
     * as power and propulsion do". The design range spans 1.0..100.0 GHz; this is the exact
     * midpoint (50.5 GHz), chosen so a freshly placed mount starts neither trivially easy nor
     * trivially hard to match against a shield tuned anywhere in the band — a mount placed at
     * either extreme would silently favour one side of {@code ShieldFrequencyMath}'s curve before
     * any player had a reason to retune it. A crew that wants a different frequency retunes the
     * mount through the existing station command path; this is only the block-placement default.
     */
    public static final int DEFAULT_FREQUENCY_DECI_GHZ =
            (ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ + ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ) / 2;

    /**
     * Structural hit points every freshly placed standard mount starts with; a light or capital
     * one starts at its class's {@link ComponentGrade#freshHealth()}.
     */
    public static final ComponentHealth DEFAULT_HEALTH = ComponentGrade.STANDARD.freshHealth();

    /**
     * What a placed or broken mount invalidates: {@link InvalidationTopic#POWER_TOPOLOGY} because
     * ADR-0028 D1 attaches a weapon mount to the power allocator by adjacency exactly as a thruster
     * or emitter is, and {@link InvalidationTopic#COMPONENT_INDEX} because nothing about weapon
     * simulation caches an actuator/emitter-style per-ship set the way {@code PropulsionSystem} or
     * {@code ShieldSystem} do — {@code WeaponSystem} reads mounts fresh by capability query every
     * tick, so the general component-index topic every capability-queried type already invalidates
     * on is the correct, narrowest one here rather than inventing a weapon-specific topic nothing
     * consumes.
     */
    private static final Set<InvalidationTopic> TOPICS =
            Set.of(InvalidationTopic.POWER_TOPOLOGY, InvalidationTopic.COMPONENT_INDEX);

    private WeaponDiscoveryRules() {
    }

    /**
     * Registers both mount block rules into a discovery catalog.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        GradedBlocks.register(
                catalog,
                WeaponTypes.BEAM_MOUNT_BLOCK,
                WeaponTypes.BEAM_GRADES,
                WeaponTypes.BEAM_MOUNT,
                TOPICS,
                (sample, grade) -> discover(sample, WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, grade));
        GradedBlocks.register(
                catalog,
                WeaponTypes.SPINAL_MOUNT_BLOCK,
                WeaponTypes.SPINAL_GRADES,
                WeaponTypes.SPINAL_MOUNT,
                TOPICS,
                (sample, grade) -> discover(sample, WeaponTypes.SPINAL_MOUNT, WeaponKind.SPINAL, grade));
        // Issue #272: the phaser array, in all three classes, off the same block shape. Its facing
        // is the centre of its arc, exactly as a turret's facing is the centre of its tolerance.
        GradedBlocks.register(
                catalog,
                WeaponTypes.PHASER_ARRAY_BLOCK,
                WeaponTypes.PHASER_ARRAY_GRADES,
                WeaponTypes.PHASER_ARRAY,
                TOPICS,
                (sample, grade) -> discover(sample, WeaponTypes.PHASER_ARRAY, WeaponKind.PHASER_ARRAY, grade));
        GradedBlocks.register(
                catalog,
                WeaponTypes.NULLSTAR_LAUNCHER_BLOCK,
                WeaponTypes.NULLSTAR_GRADES,
                WeaponTypes.NULLSTAR_MOUNT,
                TOPICS,
                (sample, grade) -> discover(sample, WeaponTypes.NULLSTAR_MOUNT, WeaponKind.NULLSTAR, grade));
        // Issue #716: the flak cannon, in all three classes. Its facing is the centre of its arc.
        GradedBlocks.register(
                catalog,
                WeaponTypes.FLAK_CANNON_BLOCK,
                WeaponTypes.FLAK_GRADES,
                WeaponTypes.FLAK_MOUNT,
                TOPICS,
                (sample, grade) -> discover(sample, WeaponTypes.FLAK_MOUNT, WeaponKind.FLAK, grade));
    }

    /**
     * The ship-local direction a mount placed this way aims and fires along.
     *
     * <p>Unlike a thruster's opposed thrust axis, a weapon's forward axis is literally where the
     * block points — see the class note for why the negation {@code ThrusterDiscoveryRules} takes
     * does not apply here.
     *
     * @param barrelFacing the way the placed block points, which is where it aims
     * @return the unit ship-local forward axis
     */
    public static ModelVector forwardAxisOf(BlockFacing barrelFacing) {
        return BlockFacingAxes.shipLocalAxis(barrelFacing);
    }

    /**
     * The extension a freshly placed mount of one kind starts with.
     *
     * @param typeId one of the two mount types
     * @param kind the weapon kind, redundant with typeId but avoids a catalog lookup on every read
     * @return the payload a rule would author
     */
    public static WeaponExtension defaultExtension(ComponentTypeId typeId, WeaponKind kind) {
        return new WeaponExtension(typeId, kind, DEFAULT_FREQUENCY_DECI_GHZ, WeaponState.initial());
    }

    private static Optional<DiscoveredComponent> discover(
            BlockSample sample, ComponentTypeId type, WeaponKind kind, ComponentGrade grade) {
        Optional<BlockFacing> facing = sample.facing();
        if (facing.isEmpty()) {
            // No facing, no forward axis, no weapon. See the class note: refusing is the honest
            // answer, exactly as ThrusterDiscoveryRules refuses an unoriented actuator.
            return Optional.empty();
        }
        ModelVector forward = forwardAxisOf(facing.orElseThrow());
        return Optional.of(new DiscoveredComponent(
                type,
                new ComponentPlacement(sample.cell(), forward),
                grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(defaultExtension(type, kind)),
                grade));
    }

    /**
     * Whether a block type is one of the two this class registers.
     *
     * @param block the block type
     * @return true when placing it authors a weapon mount
     */
    public static boolean isWeaponMountBlock(BlockTypeId block) {
        return GradedBlocks.isVariantOf(block, WeaponTypes.BEAM_MOUNT_BLOCK, WeaponTypes.BEAM_GRADES)
                || GradedBlocks.isVariantOf(block, WeaponTypes.SPINAL_MOUNT_BLOCK, WeaponTypes.SPINAL_GRADES)
                || GradedBlocks.isVariantOf(block, WeaponTypes.PHASER_ARRAY_BLOCK, WeaponTypes.PHASER_ARRAY_GRADES)
                || GradedBlocks.isVariantOf(block, WeaponTypes.NULLSTAR_LAUNCHER_BLOCK, WeaponTypes.NULLSTAR_GRADES)
                || GradedBlocks.isVariantOf(block, WeaponTypes.FLAK_CANNON_BLOCK, WeaponTypes.FLAK_GRADES);
    }
}

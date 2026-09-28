package dev.voidcraft.domain.launcher;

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
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.launcher.MagazineTuning;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import java.util.Set;

/**
 * How a placed launcher mount or magazine block becomes the component {@code LauncherSystem} can
 * charge, feed, and fire.
 *
 * <p>ADR-0010 D1's later-issue-registers-its-own-rule pattern, exactly as {@code
 * WeaponDiscoveryRules} is for beam/spinal mounts. A launcher mount is oriented exactly like a
 * weapon mount — {@link LauncherSystem#requestLaunch} checks the requested aim direction against
 * the mount's {@code ComponentPlacement.forward()} arc tolerance the same way {@code WeaponSystem}
 * does — so {@link #forwardAxisOf} makes the same one-line decision {@code
 * WeaponDiscoveryRules.forwardAxisOf} does (the block's facing, not the opposed axis), and this
 * class refuses a sample with no facing for the same reason.
 *
 * <p><b>The magazine has no orientation and no launcher to point at on placement.</b> {@link
 * ComponentDiscoveryRule} is a pure function of one {@code BlockSample} with no access to a ship's
 * other components — the same limitation {@code ShieldDiscoveryRules}' own javadoc documents for
 * region association ("it cannot classify a position into a region... {@code ShieldSystem} does
 * that itself, reacting to {@code ComponentListener} events — see ADR-0048") — so a magazine
 * discovery rule cannot resolve a real {@code ComponentKey} for {@link MagazineExtension#feedsLauncher()}
 * at placement time. It authors every magazine unassociated ({@code Optional.empty()}), and {@link
 * LauncherMagazineAssociationSystem} assigns the nearest operational launcher mount afterward,
 * exactly mirroring {@code ShieldSystem}'s own dirty-then-reconcile pattern. See ADR-0049 for the
 * documented decision this issue makes for that association rule.
 */
public final class LauncherDiscoveryRules {

    /**
     * Structural hit points every freshly placed standard launcher component starts with; a light
     * or capital one starts at its class's {@link ComponentGrade#freshHealth()}.
     */
    public static final ComponentHealth DEFAULT_HEALTH = ComponentGrade.STANDARD.freshHealth();

    /**
     * The munition family every freshly placed launcher mount and magazine starts chambered/loaded
     * with. Uniform, per the issue's "uniform default ratings, stated explicitly" requirement — a
     * crew retunes through the existing station command path. Torpedo rather than missile because
     * it is the family {@code DevFixtureRig}'s own fixture rig already defaults to, keeping a
     * block-built launcher's default directly comparable to the fixture-installed oracle.
     */
    public static final MunitionKind DEFAULT_MUNITION_KIND = MunitionKind.TORPEDO;

    /** The forward vector a freshly placed magazine is authored with; see the class note. */
    private static final ModelVector MAGAZINE_DEFAULT_FORWARD = new ModelVector(0, 1, 0);

    /**
     * What a placed or broken launcher mount invalidates. See {@code WeaponDiscoveryRules}' own
     * note: {@link InvalidationTopic#POWER_TOPOLOGY} for ADR-0036 D4's adjacency-attached demand,
     * {@link InvalidationTopic#COMPONENT_INDEX} because {@code LauncherSystem} reads mounts fresh
     * by capability query every tick rather than caching a per-ship set.
     */
    private static final Set<InvalidationTopic> MOUNT_TOPICS =
            Set.of(InvalidationTopic.POWER_TOPOLOGY, InvalidationTopic.COMPONENT_INDEX);

    /**
     * What a placed or broken magazine invalidates. No {@link InvalidationTopic#POWER_TOPOLOGY}: a
     * magazine draws no power (see {@code LauncherSystem.solve}'s own note that {@code
     * MagazineTuning} has no watts field). {@link InvalidationTopic#COMPONENT_INDEX} because a new
     * or removed magazine changes what {@code LauncherMagazineAssociationSystem} has to reconcile.
     */
    private static final Set<InvalidationTopic> MAGAZINE_TOPICS = Set.of(InvalidationTopic.COMPONENT_INDEX);

    private LauncherDiscoveryRules() {
    }

    /**
     * Registers both the launcher mount and the magazine block rule into a discovery catalog.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        GradedBlocks.register(
                catalog,
                LauncherTypes.LAUNCHER_MOUNT_BLOCK,
                LauncherTypes.GRADES,
                LauncherTypes.LAUNCHER_MOUNT,
                MOUNT_TOPICS,
                LauncherDiscoveryRules::discoverMount);
        GradedBlocks.register(
                catalog,
                LauncherTypes.MAGAZINE_BLOCK,
                LauncherTypes.GRADES,
                LauncherTypes.MAGAZINE,
                MAGAZINE_TOPICS,
                LauncherDiscoveryRules::discoverMagazine);
    }

    /**
     * The munition a freshly placed launcher or magazine of one class is chambered or loaded
     * with: a light launcher is a missile rack, so its launcher and magazine start on missiles;
     * standard and capital start on {@link #DEFAULT_MUNITION_KIND}, torpedoes.
     *
     * @param grade the placed block's class
     * @return the munition
     */
    public static MunitionKind defaultMunitionFor(ComponentGrade grade) {
        return grade == ComponentGrade.LIGHT ? MunitionKind.MISSILE : DEFAULT_MUNITION_KIND;
    }

    /**
     * The ship-local direction a launcher mount placed this way aims and fires along. Not negated,
     * for the same reason {@code WeaponDiscoveryRules.forwardAxisOf} is not: the facing is literally
     * the aim direction, not an exhaust direction to react against.
     *
     * @param barrelFacing the way the placed block points
     * @return the unit ship-local forward axis
     */
    public static ModelVector forwardAxisOf(BlockFacing barrelFacing) {
        return BlockFacingAxes.shipLocalAxis(barrelFacing);
    }

    /**
     * The extension a freshly placed launcher mount starts with.
     *
     * @return the payload a rule would author
     */
    public static LauncherExtension defaultLauncherExtension() {
        return defaultLauncherExtension(ComponentGrade.STANDARD);
    }

    /**
     * The extension a freshly placed launcher mount of one class starts with.
     *
     * @param grade the placed block's class
     * @return the payload a rule would author
     */
    public static LauncherExtension defaultLauncherExtension(ComponentGrade grade) {
        return new LauncherExtension(
                LauncherTypes.LAUNCHER_MOUNT, defaultMunitionFor(grade), LauncherState.initial());
    }

    /**
     * The extension a freshly placed, unassociated magazine starts with.
     *
     * @return the payload a rule would author
     */
    public static MagazineExtension defaultMagazineExtension() {
        return defaultMagazineExtension(ComponentGrade.STANDARD);
    }

    /**
     * The extension a freshly placed, unassociated magazine of one class starts with: full, at its
     * class's capacity for the munition its class starts on.
     *
     * @param grade the placed block's class
     * @return the payload a rule would author
     */
    public static MagazineExtension defaultMagazineExtension(ComponentGrade grade) {
        MunitionKind kind = defaultMunitionFor(grade);
        MagazineTuning tuning = MagazineTuning.forKind(kind, grade);
        return new MagazineExtension(
                LauncherTypes.MAGAZINE,
                Optional.empty(),
                kind,
                MagazineState.initial(tuning, kind));
    }

    private static Optional<DiscoveredComponent> discoverMount(BlockSample sample, ComponentGrade grade) {
        Optional<BlockFacing> facing = sample.facing();
        if (facing.isEmpty()) {
            return Optional.empty();
        }
        ModelVector forward = forwardAxisOf(facing.orElseThrow());
        return Optional.of(new DiscoveredComponent(
                LauncherTypes.LAUNCHER_MOUNT,
                new ComponentPlacement(sample.cell(), forward),
                grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(defaultLauncherExtension(grade)),
                grade));
    }

    private static Optional<DiscoveredComponent> discoverMagazine(BlockSample sample, ComponentGrade grade) {
        return Optional.of(new DiscoveredComponent(
                LauncherTypes.MAGAZINE,
                new ComponentPlacement(sample.cell(), MAGAZINE_DEFAULT_FORWARD),
                grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(defaultMagazineExtension(grade)),
                grade));
    }

    /**
     * Whether a block type is one of the two this class registers.
     *
     * @param block the block type
     * @return true when placing it authors a launcher mount or magazine
     */
    public static boolean isLauncherBlock(BlockTypeId block) {
        return GradedBlocks.isVariantOf(block, LauncherTypes.LAUNCHER_MOUNT_BLOCK, LauncherTypes.GRADES)
                || GradedBlocks.isVariantOf(block, LauncherTypes.MAGAZINE_BLOCK, LauncherTypes.GRADES);
    }
}

package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import java.util.Set;

/**
 * The physical discovery rules that author door components from placed door blocks.
 *
 * <p>ADR-0010 keeps the production discovery catalog empty until the gameplay issue that owns a
 * block registers its rule; Issue #28 is that issue for the two door blocks. Both rules name
 * {@code ATMOSPHERE_TOPOLOGY} so a committed block edit reaches the compartment system as a typed
 * invalidation rather than a rescan.
 *
 * <p>A freshly placed door is <b>closed</b>, for the same reason a freshly placed breaker is
 * closed: placing a door must not silently open a path between a pressurised room and whatever is
 * on the other side. Bulkhead grading is not part of the component — it follows the block through
 * {@link ProductionSealCatalog}.
 */
public final class AtmosphereDiscoveryRules {

    /**
     * Structural hit points every freshly placed door, standard life-support unit and airlock
     * controller starts with; a light or capital life-support unit starts at its class's
     * {@link ComponentGrade#freshHealth()}.
     */
    public static final ComponentHealth DEFAULT_HEALTH = ComponentGrade.STANDARD.freshHealth();

    private static final ModelVector DEFAULT_FORWARD = new ModelVector(0, 1, 0);
    private static final Set<InvalidationTopic> TOPICS =
            Set.of(InvalidationTopic.ATMOSPHERE_TOPOLOGY);

    private AtmosphereDiscoveryRules() {
    }

    /**
     * Registers both door block rules, the life-support unit rule, and the airlock controller rule
     * into a discovery catalog.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        registerDoor(catalog, AtmosphereTypes.PRESSURE_DOOR);
        registerDoor(catalog, AtmosphereTypes.BLAST_DOOR);
        registerDoor(catalog, AtmosphereTypes.BAY_LEAF_BLOCK);
        registerLifeSupport(catalog);
        registerAirlockController(catalog);
    }

    private static void registerDoor(ComponentDiscoveryCatalog catalog, BlockTypeId block) {
        var type = block.equals(AtmosphereTypes.BAY_LEAF_BLOCK) ? AtmosphereTypes.BAY_LEAF : AtmosphereTypes.DOOR;
        DoorExtension closed = type.equals(AtmosphereTypes.BAY_LEAF) ? DoorExtension.LEAF_CLOSED : DoorExtension.CLOSED;
        catalog.register(block, type, TOPICS, sample -> Optional.of(
                new DiscoveredComponent(
                        type,
                        new ComponentPlacement(sample.cell(), DEFAULT_FORWARD),
                        DEFAULT_HEALTH,
                        ComponentOperatingState.OPERATIONAL,
                        Optional.of(closed))));
    }

    /**
     * A freshly placed life-support unit is <b>on</b>, which is the opposite of the door rule and
     * deliberately so. A door that opens itself when placed breaches a seal nobody asked it to; a
     * life-support unit that stays off when placed silently fails to keep a room breathable, and
     * the safe default is the one whose failure mode is visible.
     *
     * <p>It names {@code ATMOSPHERE_TOPOLOGY} like the doors do, though for a duller reason: the
     * unit block is solid, so bolting one into a room takes a cell of air out of it and the room's
     * volume and boundary faces both move. Nothing about the unit's <em>behaviour</em> is
     * topological — it neither seals a doorway nor conducts one — but the block occupies space, and
     * a compartment whose volume is stale prices its own pressure wrongly.
     */
    private static void registerLifeSupport(ComponentDiscoveryCatalog catalog) {
        GradedBlocks.register(
                catalog,
                AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK,
                AtmosphereTypes.LIFE_SUPPORT_GRADES,
                AtmosphereTypes.LIFE_SUPPORT,
                TOPICS,
                (sample, grade) -> Optional.of(new DiscoveredComponent(
                        AtmosphereTypes.LIFE_SUPPORT,
                        new ComponentPlacement(sample.cell(), DEFAULT_FORWARD),
                        grade.freshHealth(),
                        ComponentOperatingState.OPERATIONAL,
                        Optional.of(LifeSupportExtension.ENABLED),
                        grade)));
    }

    /**
     * A freshly placed airlock controller is <b>parked</b>, which follows the door rule rather than
     * the life-support one and deliberately so. The failure mode of a controller that starts parked
     * is a lock that does nothing until someone asks it to, which is visible the moment anyone
     * tries; the failure mode of one that starts cycling is a hull that opens itself to space while
     * the builder is still placing blocks.
     *
     * <p>It names {@code ATMOSPHERE_TOPOLOGY} for the dull reason the life-support unit does: the
     * block is solid, so bolting one into a lock takes a cell of air out of it, and a compartment
     * whose volume is stale prices its own pressure wrongly — which for a lock is the number the
     * interlock is about to be decided on.
     */
    private static void registerAirlockController(ComponentDiscoveryCatalog catalog) {
        catalog.register(
                AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK,
                AtmosphereTypes.AIRLOCK_CONTROLLER,
                TOPICS,
                sample -> Optional.of(new DiscoveredComponent(
                        AtmosphereTypes.AIRLOCK_CONTROLLER,
                        new ComponentPlacement(sample.cell(), DEFAULT_FORWARD),
                        DEFAULT_HEALTH,
                        ComponentOperatingState.OPERATIONAL,
                        Optional.of(AirlockExtension.PARKED))));
    }
}

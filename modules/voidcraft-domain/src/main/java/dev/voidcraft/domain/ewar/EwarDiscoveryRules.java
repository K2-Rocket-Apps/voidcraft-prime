package dev.voidcraft.domain.ewar;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import java.util.Set;

/**
 * How a placed emitter block becomes an emitter the electronic-warfare solve can find.
 *
 * <p>ADR-0010 D1 left the discovery catalog empty on purpose and said "a later gameplay issue
 * registers its block rule together with the real type it implements". This is that, for Issue
 * #36's two types. Without it the blocks would be decoration: placeable, breakable, and invisible
 * to every system that matters.
 *
 * <p>Both start in {@link EwarMode#STANDBY}, matching the rig's own choice and the reasoning
 * {@code AtmosphereDiscoveryRules} states for a closed door — the safe default is the one whose
 * failure mode is visible. An emitter that began radiating the moment somebody placed it would jam
 * every scan on the ship that built it, and the crew's first evidence would be their own sensors
 * quietly getting worse.
 */
public final class EwarDiscoveryRules {

    /** Structural hit points a freshly placed emitter starts with. */
    public static final ComponentHealth DEFAULT_HEALTH = ComponentGrade.STANDARD.freshHealth();

    /**
     * Which way a freshly placed emitter points.
     *
     * <p>Up, matching every other discovery rule in the repository. It matters more here than it
     * does for a conduit, because an emitter's arc is measured off its boresight: a jammer placed
     * flat covers the hemisphere above the hull rather than the one an attacker is in. Facing is
     * the blocks epic's to give these, and until it does, one documented default beats an
     * undocumented one.
     */
    private static final ModelVector DEFAULT_FORWARD = new ModelVector(0, 1, 0);

    /**
     * The boresight a placed emitter gets.
     *
     * <p>Exposed so a test can build the emitter a player would actually get rather than one aimed
     * conveniently at the target. A review found that every existing test aimed the fixture's
     * jammer straight at the victim, so none of them could see that a rule-authored emitter points
     * somewhere else entirely.
     *
     * @return the forward vector
     */
    public static ModelVector placementForward() {
        return DEFAULT_FORWARD;
    }

    /**
     * What a placed or broken emitter invalidates.
     *
     * <p>{@link InvalidationTopic#POWER_TOPOLOGY}, because an emitter is a power load and the
     * allocator's view of the ship has to change when one appears. There is no electronic-warfare
     * topic: the field is rebuilt from scratch every tick rather than cached, so nothing downstream
     * holds a view of it that could go stale.
     */
    private static final Set<InvalidationTopic> TOPICS = Set.of(InvalidationTopic.POWER_TOPOLOGY);

    private EwarDiscoveryRules() {
    }

    /**
     * Registers both emitter block rules into a discovery catalog.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        register(catalog, EwarTypes.JAMMER_ARRAY_BLOCK, EwarTypes.JAMMER_ARRAY);
        register(catalog, EwarTypes.DECOY_LAUNCHER_BLOCK, EwarTypes.DECOY_LAUNCHER);
    }

    private static void register(
            ComponentDiscoveryCatalog catalog, BlockTypeId block, ComponentTypeId type) {
        GradedBlocks.register(catalog, block, EwarTypes.GRADES, type, TOPICS,
                (sample, grade) -> Optional.of(new DiscoveredComponent(
                        type,
                        new ComponentPlacement(sample.cell(), DEFAULT_FORWARD),
                        grade.freshHealth(),
                        ComponentOperatingState.OPERATIONAL,
                        // Both descriptors are withRequiredExtension, so the registry refuses a
                        // registration that does not carry one. This is not optional decoration.
                        Optional.of(new EwarExtension(type, EwarMode.STANDBY)),
                        grade)));
    }
}

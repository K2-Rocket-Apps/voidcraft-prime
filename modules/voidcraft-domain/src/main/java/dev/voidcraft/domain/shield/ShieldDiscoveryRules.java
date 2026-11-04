package dev.voidcraft.domain.shield;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentDiscoveryRule;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import java.util.Set;

/**
 * How a placed shield emitter block becomes the physical emitter component {@code ShieldSystem}
 * can associate with a region.
 *
 * <p>ADR-0010 D1 left the discovery catalog empty on purpose and said "a later gameplay issue
 * registers its block rule together with the real type it implements". Issue #130 was that issue
 * for propulsion; this is that issue for the emitter {@link ShieldEmitterTypes#EMITTER} already
 * registers. Until it existed, every emitter in the repository came from
 * {@code /voidcraftdev fixture install}, which authors the component directly and assigns its
 * region by a hard-coded loop index over {@code ShieldRegion.values()} — so a player could not
 * choose where an emitter went, and ADR-0021's positional consequences (a region recharges only
 * from its own operational emitters, and a damaged emitter degrades only its own region) were
 * unreachable.
 *
 * <p><b>Unlike {@code ThrusterDiscoveryRules}, this rule never refuses.</b> {@link
 * ShieldEmitterTypes#emitterDescriptor()} carries no extension and no orientation — see its own
 * javadoc: "association lives on the shield bank, not on the component" — so there is no per-block
 * fact (a missing facing, a missing rating) that would make an authored emitter invalid the way an
 * unoriented thruster would be. Region association is not this rule's job either: {@link
 * ComponentDiscoveryRule} is a pure, side-effect-free function of one {@code BlockSample} with no
 * access to a ship's field geometry, so it cannot classify a position into a region. {@code
 * ShieldSystem} does that itself, reacting to the {@link
 * dev.voidcraft.domain.component.ComponentListener} events this rule's authored components raise
 * — see ADR-0048. Since its Amendment 1 a player's emitter carries the side it was placed against as its block's
 * facing, and {@code ShieldSystem} reads that facing from the block when it associates the emitter; an emitter with
 * no facing (one nobody aimed) still serves the region its position implies. The component itself is the same
 * either way, so this rule is unchanged.
 */
public final class ShieldDiscoveryRules {

    /** Structural hit points every freshly placed emitter starts with. */
    public static final ComponentHealth DEFAULT_HEALTH = ComponentGrade.STANDARD.freshHealth();

    /**
     * The forward vector every freshly placed emitter is authored with. Meaningless for this
     * type — it carries no extension that reads it, and it is not the boundary that decides which
     * region the emitter serves, unlike {@code ThrusterDiscoveryRules#thrustAxisOf}. Present only
     * because {@link ComponentPlacement} requires one, exactly as {@code PowerDiscoveryRules}'
     * own {@code DEFAULT_FORWARD} is.
     */
    private static final ModelVector DEFAULT_FORWARD = new ModelVector(0, 1, 0);

    /**
     * What a placed or broken emitter invalidates.
     *
     * <p>{@link InvalidationTopic#SHIELD_STATE} because a region's recharge and emitter-health
     * bookkeeping is exactly what a new or destroyed emitter falsifies — it is the topic {@code
     * ShieldSystem} and {@code ShieldPowerSystem} already journal their own commits under.
     * {@link InvalidationTopic#POWER_TOPOLOGY} as well: ADR-0016 attaches an emitter to a network
     * by adjacency exactly as it already does for the fixture-installed emitters {@code
     * PowerAllocationSystem} has queried by {@link ShieldEmitterTypes#SHIELD_EMITTER} since Issue
     * #21, so an emitter appearing beside a conduit changes the power graph's load precisely as a
     * thruster does.
     */
    private static final Set<InvalidationTopic> TOPICS =
            Set.of(InvalidationTopic.SHIELD_STATE, InvalidationTopic.POWER_TOPOLOGY);

    private ShieldDiscoveryRules() {
    }

    /**
     * Registers the emitter block rule into a discovery catalog.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        GradedBlocks.register(
                catalog,
                ShieldEmitterTypes.EMITTER_BLOCK,
                ShieldEmitterTypes.GRADES,
                ShieldEmitterTypes.EMITTER,
                TOPICS,
                ShieldDiscoveryRules::discover);
    }

    private static Optional<DiscoveredComponent> discover(BlockSample sample, ComponentGrade grade) {
        return Optional.of(new DiscoveredComponent(
                ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(sample.cell(), DEFAULT_FORWARD),
                grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                grade));
    }
}

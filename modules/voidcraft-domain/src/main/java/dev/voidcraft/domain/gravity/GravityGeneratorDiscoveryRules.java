package dev.voidcraft.domain.gravity;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import java.util.Set;

/** Registers the discovery rule for a placed gravity generator (ADR-0079). */
public final class GravityGeneratorDiscoveryRules {

    /** A generator starts with the same integrity as other hull fittings. */
    public static final ComponentHealth DEFAULT_HEALTH = new ComponentHealth(100, 100);

    /** A generator's field is a sphere; it has no facing. */
    public static final ModelVector UP = new ModelVector(0, 1, 0);

    /** It is a power load, so the power view depends on it. */
    private static final Set<InvalidationTopic> TOPICS = Set.of(InvalidationTopic.POWER_TOPOLOGY);

    private GravityGeneratorDiscoveryRules() {
    }

    /**
     * Adds the generator rule to a shared discovery catalog.
     *
     * @param catalog the physical component catalog
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        catalog.register(GravityGeneratorTypes.GENERATOR_BLOCK, GravityGeneratorTypes.GENERATOR, TOPICS,
                sample -> Optional.of(new DiscoveredComponent(
                        GravityGeneratorTypes.GENERATOR,
                        new ComponentPlacement(sample.cell(), UP),
                        DEFAULT_HEALTH,
                        ComponentOperatingState.OPERATIONAL,
                        Optional.empty())));
    }
}

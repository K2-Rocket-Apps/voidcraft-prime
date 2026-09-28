package dev.voidcraft.domain.transit;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import java.util.Set;

/** Registers the discovery rule for a placed turbolift pad (Issue #281). */
public final class TurboliftDiscoveryRules {

    /** A pad starts with the same integrity as other hull fittings. */
    public static final ComponentHealth DEFAULT_HEALTH = new ComponentHealth(100, 100);

    /** A pad has no facing: it is ridden from above, whichever way the rider looks. */
    public static final ModelVector UP = new ModelVector(0, 1, 0);

    /** Only the component index cares: the stop list is read from it on demand. */
    private static final Set<InvalidationTopic> TOPICS = Set.of(InvalidationTopic.COMPONENT_INDEX);

    private TurboliftDiscoveryRules() {
    }

    /**
     * Adds the pad rule to a shared discovery catalog.
     *
     * @param catalog the physical component catalog
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        catalog.register(TurboliftTypes.TURBOLIFT_BLOCK, TurboliftTypes.TURBOLIFT, TOPICS,
                sample -> Optional.of(new DiscoveredComponent(
                        TurboliftTypes.TURBOLIFT,
                        new ComponentPlacement(sample.cell(), UP),
                        DEFAULT_HEALTH,
                        ComponentOperatingState.OPERATIONAL,
                        Optional.empty())));
    }
}

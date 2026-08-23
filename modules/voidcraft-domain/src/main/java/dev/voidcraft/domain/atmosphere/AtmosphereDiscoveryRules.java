package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.model.block.BlockTypeId;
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

    /** Structural hit points every freshly placed door starts with. */
    public static final ComponentHealth DEFAULT_HEALTH = new ComponentHealth(100, 100);

    private static final ModelVector DEFAULT_FORWARD = new ModelVector(0, 1, 0);
    private static final Set<InvalidationTopic> TOPICS =
            Set.of(InvalidationTopic.ATMOSPHERE_TOPOLOGY);

    private AtmosphereDiscoveryRules() {
    }

    /**
     * Registers both door block rules into a discovery catalog.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        register(catalog, AtmosphereTypes.PRESSURE_DOOR);
        register(catalog, AtmosphereTypes.BLAST_DOOR);
    }

    private static void register(ComponentDiscoveryCatalog catalog, BlockTypeId block) {
        catalog.register(block, AtmosphereTypes.DOOR, TOPICS, sample -> new DiscoveredComponent(
                AtmosphereTypes.DOOR,
                new ComponentPlacement(sample.cell(), DEFAULT_FORWARD),
                DEFAULT_HEALTH,
                ComponentOperatingState.OPERATIONAL,
                Optional.of(DoorExtension.CLOSED)));
    }
}

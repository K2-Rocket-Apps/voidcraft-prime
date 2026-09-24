package dev.voidcraft.domain.viewscreen;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import java.util.Set;

/** Registers the physical discovery rule for a hull-mounted camera. */
public final class HullCameraDiscoveryRules {

    /** A newly placed camera begins with the same physical integrity as other hull components. */
    public static final ComponentHealth DEFAULT_HEALTH = new ComponentHealth(100, 100);

    /**
     * The discovery sample contract deliberately has no block-state payload, so this is only the
     * component record's stable fallback. The placed block's synchronized {@code FACING} property
     * remains the renderer's actual ship-local view axis; see ADR-0046.
     */
    public static final ModelVector DEFAULT_FORWARD = new ModelVector(0, 0, -1);

    private static final Set<InvalidationTopic> TOPICS = Set.of(InvalidationTopic.POWER_TOPOLOGY);

    private HullCameraDiscoveryRules() {
    }

    /**
     * Adds the single camera-block rule to a shared component discovery catalog.
     *
     * @param catalog the physical component catalog
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        catalog.register(HullCameraTypes.HULL_CAMERA_BLOCK, HullCameraTypes.HULL_CAMERA, TOPICS,
                sample -> Optional.of(new DiscoveredComponent(
                        HullCameraTypes.HULL_CAMERA,
                        new ComponentPlacement(sample.cell(), DEFAULT_FORWARD),
                        DEFAULT_HEALTH,
                        ComponentOperatingState.OPERATIONAL,
                        Optional.empty())));
    }
}

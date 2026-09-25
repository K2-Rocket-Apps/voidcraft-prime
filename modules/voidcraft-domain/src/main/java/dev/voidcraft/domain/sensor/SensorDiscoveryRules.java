package dev.voidcraft.domain.sensor;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import java.util.Set;

/** How placed sensor arrays become the directional components the authoritative sweep reads. */
public final class SensorDiscoveryRules {

    /** Freshly fitted arrays have the same intact physical condition. */
    public static final ComponentHealth DEFAULT_HEALTH = new ComponentHealth(100, 100);

    /** New arrays begin illuminating with their configured, unmodified ACTIVE envelope. */
    public static final SensorMode DEFAULT_MODE = SensorMode.ACTIVE;

    /** A new array changes the sweep's hardware set and the power topology that supplies it. */
    private static final Set<InvalidationTopic> TOPICS =
            Set.of(InvalidationTopic.SENSOR_TOPOLOGY, InvalidationTopic.POWER_TOPOLOGY);

    private SensorDiscoveryRules() {
    }

    /** Registers both placed array rules into a component-discovery catalog. */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        catalog.register(
                SensorTypes.SEARCH_ARRAY_BLOCK,
                SensorTypes.SEARCH_ARRAY,
                TOPICS,
                sample -> discover(sample, SensorTypes.SEARCH_ARRAY));
        catalog.register(
                SensorTypes.SURVEY_ARRAY_BLOCK,
                SensorTypes.SURVEY_ARRAY,
                TOPICS,
                sample -> discover(sample, SensorTypes.SURVEY_ARRAY));
    }

    /**
     * A scan is directional today: the sweep transforms this forward vector into world space for
     * its boresight, arc, and occlusion tests. A sample without facing therefore authors nothing
     * instead of silently becoming an omnidirectional sensor.
     */
    private static Optional<DiscoveredComponent> discover(BlockSample sample, ComponentTypeId type) {
        return sample.facing().map(facing -> new DiscoveredComponent(
                type,
                new ComponentPlacement(sample.cell(), BlockFacingAxes.shipLocalAxis(facing)),
                DEFAULT_HEALTH,
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new SensorExtension(type, DEFAULT_MODE))));
    }
}

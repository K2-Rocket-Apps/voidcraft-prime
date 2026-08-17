package dev.voidcraft.model.topology;

/**
 * A derived view that may need localized rebuilding after structure or component state changes.
 *
 * <p>The values are routing topics, not implementations. They let power, atmosphere, damage,
 * sensor, and shield work subscribe to the same bounded invalidation pipeline without making the
 * component registry depend on any of those systems.
 */
public enum InvalidationTopic {

    /** Physical cells must be compared with the component registry. */
    COMPONENT_DISCOVERY,

    /** Component identity, placement, capability, or ownership changed. */
    COMPONENT_INDEX,

    /** A power-network view depends on the affected component or region. See ADR-0012. */
    POWER_TOPOLOGY,

    /** A future atmosphere view may depend on the affected component or region. */
    ATMOSPHERE_TOPOLOGY,

    /** A damage plan committed or a split observation was inconclusive. See ADR-0020. */
    DAMAGE_TOPOLOGY,

    /** A future sensor index may depend on the affected component or region. */
    SENSOR_TOPOLOGY,

    /** Six-region shield state or a classified hit changed. See ADR-0013. */
    SHIELD_STATE,

    /** The cached actuator set feeding control allocation changed. See ADR-0014. */
    PROPULSION_STATE,

    /** Helm session, token, or admitted intent changed. See ADR-0015. */
    HELM_STATE,

    /** Allocated generation, storage, or consumer shares changed. See ADR-0016. */
    POWER_ALLOCATION,

    /** Reactor mode, thermal alarm, overload stress, or a protective trip changed. See ADR-0017. */
    THERMAL_STATE,

    /** A station session, control lease, or admitted command changed. See ADR-0018. */
    STATION_STATE,

    /** Sector residency, activity, or a ship's sector transition changed. See ADR-0025. */
    SPACE_TOPOLOGY
}

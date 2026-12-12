package dev.voidcraft.replication.bridge;

import dev.voidcraft.contract.bridge.HelmImpactProjection;
import dev.voidcraft.contract.bridge.HelmWarningProjection;
import dev.voidcraft.contract.bridge.TowState;
import dev.voidcraft.domain.atmosphere.DecompressionSystem;
import dev.voidcraft.domain.bridge.BridgeAlertSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.condition.ShipConditionSystem;
import dev.voidcraft.domain.hazard.HazardSystem;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.navigation.NavigableContacts;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.shield.ShieldPowerView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.replication.station.CrewNames;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * The committed authoritative state one bridge readout is derived from, bundled once.
 *
 * <p>A record rather than seven parameters threaded through the coordinator: the set is fixed by
 * what the four projectors already read, every member is a system this module is allowed to name,
 * and the composition root builds exactly one of these at server start. Nothing here is stepped —
 * every read is of state a tick has already committed, which is what lets the publish phase run
 * after the simulation phase without ordering hazards.
 *
 * @param alerts the alert derivation system
 * @param helm the authoritative Helm session
 * @param components the component registry actuator health is read from
 * @param reactors the authoritative reactor/thermal system
 * @param stations the authoritative station session and lease state
 * @param registry the physical station index a lease's descriptor is resolved through
 * @param names how a resolved actor becomes something a console may display
 * @param shields the authoritative shield system, Tactical's own detail
 * @param hazards the authoritative hazard system, half of Damage Control's own detail
 * @param repairs the authoritative repair system, the other half of Damage Control's own detail
 * @param shieldPower each hull's committed shield power picture, which tells Tactical whether each
 *     region's emitters were fed this tick (Issue #162)
 * @param decompression the decompression system, whose seal and bulkhead tasks and door decisions
 *     Damage Control is shown (ADR-0068)
 * @param breaches each hull's durable breach cells
 * @param condition the one ship condition system, for equipment dark because of damage upstream
 * @param navigation each Helm seat's navigation target and the contacts it can navigate by
 *     (Issue #283); empty where no Helm target is wired
 * @param tow whether each hull is towing another or held by one (Issue #276), for its Helm's tow row;
 *     {@link TowState#NONE} for every hull where no tractor system is wired
 * @param impact each hull's last collision while it is recent (Issue #685), for its Helm's IMPACT line; empty for
 *     every hull where no collision driver is wired
 * @param warning each hull's collision warning from what her own sensors and ground probe know (Issue #685), for her
 *     Helm; empty for every hull where no warning is wired
 */
public record BridgeReadoutSources(
        BridgeAlertSystem alerts,
        HelmSystem helm,
        ComponentRegistry components,
        ReactorThermalSystem reactors,
        StationProtocol stations,
        StationRegistry registry,
        CrewNames names,
        ShieldSystem shields,
        HazardSystem hazards,
        RepairSystem repairs,
        Function<ShipKey, Optional<ShieldPowerView>> shieldPower,
        Optional<DecompressionSystem> decompression,
        ShipConditionSystem.BreachCells breaches,
        Optional<ShipConditionSystem> condition,
        Optional<NavigableContacts> navigation,
        Function<ShipKey, TowState> tow,
        Function<ShipKey, Optional<HelmImpactProjection>> impact,
        Function<ShipKey, Optional<HelmWarningProjection>> warning,
        Function<ShipKey, List<dev.voidcraft.contract.bridge.DamperRowProjection>> dampers) {

    public BridgeReadoutSources {
        Objects.requireNonNull(dampers, "dampers");
        Objects.requireNonNull(warning, "warning");
        Objects.requireNonNull(impact, "impact");
        Objects.requireNonNull(navigation, "navigation");
        Objects.requireNonNull(tow, "tow");
        Objects.requireNonNull(alerts, "alerts");
        Objects.requireNonNull(helm, "helm");
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(reactors, "reactors");
        Objects.requireNonNull(stations, "stations");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(names, "names");
        Objects.requireNonNull(shields, "shields");
        Objects.requireNonNull(hazards, "hazards");
        Objects.requireNonNull(repairs, "repairs");
        Objects.requireNonNull(shieldPower, "shieldPower");
        Objects.requireNonNull(decompression, "decompression");
        Objects.requireNonNull(breaches, "breaches");
        Objects.requireNonNull(condition, "condition");
    }

    /** The sources before Engineering's damper rows (Issue #682): no hull shows any. */
    public BridgeReadoutSources(
            BridgeAlertSystem alerts,
            HelmSystem helm,
            ComponentRegistry components,
            ReactorThermalSystem reactors,
            StationProtocol stations,
            StationRegistry registry,
            CrewNames names,
            ShieldSystem shields,
            HazardSystem hazards,
            RepairSystem repairs,
            Function<ShipKey, Optional<ShieldPowerView>> shieldPower,
            Optional<DecompressionSystem> decompression,
            ShipConditionSystem.BreachCells breaches,
            Optional<ShipConditionSystem> condition,
            Optional<NavigableContacts> navigation,
            Function<ShipKey, TowState> tow,
            Function<ShipKey, Optional<HelmImpactProjection>> impact,
            Function<ShipKey, Optional<HelmWarningProjection>> warning) {
        this(alerts, helm, components, reactors, stations, registry, names, shields, hazards, repairs, shieldPower,
                decompression, breaches, condition, navigation, tow, impact, warning, ship -> List.of());
    }

    /** The sources before the Helm's collision warning (Issue #685): no hull is warned. */
    public BridgeReadoutSources(
            BridgeAlertSystem alerts,
            HelmSystem helm,
            ComponentRegistry components,
            ReactorThermalSystem reactors,
            StationProtocol stations,
            StationRegistry registry,
            CrewNames names,
            ShieldSystem shields,
            HazardSystem hazards,
            RepairSystem repairs,
            Function<ShipKey, Optional<ShieldPowerView>> shieldPower,
            Optional<DecompressionSystem> decompression,
            ShipConditionSystem.BreachCells breaches,
            Optional<ShipConditionSystem> condition,
            Optional<NavigableContacts> navigation,
            Function<ShipKey, TowState> tow,
            Function<ShipKey, Optional<HelmImpactProjection>> impact) {
        this(alerts, helm, components, reactors, stations, registry, names, shields, hazards, repairs, shieldPower,
                decompression, breaches, condition, navigation, tow, impact, ship -> Optional.empty());
    }

    /** The sources before Issue #685: no hull reports a collision to its Helm. */
    public BridgeReadoutSources(
            BridgeAlertSystem alerts,
            HelmSystem helm,
            ComponentRegistry components,
            ReactorThermalSystem reactors,
            StationProtocol stations,
            StationRegistry registry,
            CrewNames names,
            ShieldSystem shields,
            HazardSystem hazards,
            RepairSystem repairs,
            Function<ShipKey, Optional<ShieldPowerView>> shieldPower,
            Optional<DecompressionSystem> decompression,
            ShipConditionSystem.BreachCells breaches,
            Optional<ShipConditionSystem> condition,
            Optional<NavigableContacts> navigation,
            Function<ShipKey, TowState> tow) {
        this(alerts, helm, components, reactors, stations, registry, names, shields, hazards, repairs, shieldPower,
                decompression, breaches, condition, navigation, tow, ship -> Optional.empty(),
                ship -> Optional.empty());
    }

    /**
     * The sources before Issue #276: no tractor system is wired, so no hull is towing or held.
     */
    public BridgeReadoutSources(
            BridgeAlertSystem alerts,
            HelmSystem helm,
            ComponentRegistry components,
            ReactorThermalSystem reactors,
            StationProtocol stations,
            StationRegistry registry,
            CrewNames names,
            ShieldSystem shields,
            HazardSystem hazards,
            RepairSystem repairs,
            Function<ShipKey, Optional<ShieldPowerView>> shieldPower,
            Optional<DecompressionSystem> decompression,
            ShipConditionSystem.BreachCells breaches,
            Optional<ShipConditionSystem> condition,
            Optional<NavigableContacts> navigation) {
        this(alerts, helm, components, reactors, stations, registry, names, shields, hazards, repairs, shieldPower,
                decompression, breaches, condition, navigation, ship -> TowState.NONE);
    }

    /**
     * The sources before Issue #283: no Helm navigation target is wired.
     */
    public BridgeReadoutSources(
            BridgeAlertSystem alerts,
            HelmSystem helm,
            ComponentRegistry components,
            ReactorThermalSystem reactors,
            StationProtocol stations,
            StationRegistry registry,
            CrewNames names,
            ShieldSystem shields,
            HazardSystem hazards,
            RepairSystem repairs,
            Function<ShipKey, Optional<ShieldPowerView>> shieldPower,
            Optional<DecompressionSystem> decompression,
            ShipConditionSystem.BreachCells breaches,
            Optional<ShipConditionSystem> condition) {
        this(alerts, helm, components, reactors, stations, registry, names, shields, hazards, repairs, shieldPower,
                decompression, breaches, condition, Optional.empty());
    }

    /**
     * The sources before ADR-0068: no decompression, breach or condition input, so Damage Control
     * carries its task list only.
     */
    public BridgeReadoutSources(
            BridgeAlertSystem alerts,
            HelmSystem helm,
            ComponentRegistry components,
            ReactorThermalSystem reactors,
            StationProtocol stations,
            StationRegistry registry,
            CrewNames names,
            ShieldSystem shields,
            HazardSystem hazards,
            RepairSystem repairs,
            Function<ShipKey, Optional<ShieldPowerView>> shieldPower) {
        this(alerts, helm, components, reactors, stations, registry, names, shields, hazards, repairs, shieldPower,
                Optional.empty(), ShipConditionSystem.BreachCells.NONE, Optional.empty());
    }
}

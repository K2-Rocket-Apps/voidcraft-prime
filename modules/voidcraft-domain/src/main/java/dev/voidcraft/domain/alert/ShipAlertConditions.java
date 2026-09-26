package dev.voidcraft.domain.alert;

import dev.voidcraft.domain.bridge.BridgeAlertSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.BridgeAlert;
import dev.voidcraft.model.bridge.BridgeAlertView;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.weapon.WeaponExtension;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Reads the conditions Issue #161 alerts on out of views other systems have already committed.
 *
 * <p>Nothing here is a scan. Each read is of a bounded, already-derived answer: the
 * {@link BridgeAlertView} Issue #19 derives (at most thirty-two entries), one ship's committed
 * propulsion solution, the component registry's per-ship capability index for weapon mounts, and
 * the interference field EWAR already built this tick. The composition root calls {@link #of} once
 * per ship at the alert channel's publish cadence rather than every tick.
 *
 * <p>The bridge alert view is consumed rather than re-derived so there is one answer to "is this
 * reactor in alarm": Issue #19's. This class only renames each of its entries into the typed
 * vocabulary.
 */
@CalledOn(ThreadRole.GAME)
public final class ShipAlertConditions {

    private static final String THERMAL_PREFIX = "voidcraft:thermal.";
    private static final String COLLAPSE_KEY = "voidcraft:shields.collapse";

    private final BridgeAlertSystem bridge;
    private final Function<ShipKey, Optional<PropulsionSolution>> propulsion;
    private final ComponentRegistry components;
    private final Function<ShipKey, InterferenceBand> jamming;

    /**
     * @param bridge Issue #19's derived bridge alerts
     * @param propulsion each ship's committed propulsion solution
     * @param components the component registry, read through its capability index
     * @param jamming the band of interference against each ship's own sensor suite
     */
    public ShipAlertConditions(
            BridgeAlertSystem bridge,
            Function<ShipKey, Optional<PropulsionSolution>> propulsion,
            ComponentRegistry components,
            Function<ShipKey, InterferenceBand> jamming) {
        this.bridge = Objects.requireNonNull(bridge, "bridge");
        this.propulsion = Objects.requireNonNull(propulsion, "propulsion");
        this.components = Objects.requireNonNull(components, "components");
        this.jamming = Objects.requireNonNull(jamming, "jamming");
    }

    /**
     * Every condition true of one ship now.
     *
     * @param ship the ship
     * @return its conditions, in no particular order
     */
    public List<ShipAlertCondition> of(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        List<ShipAlertCondition> conditions = new ArrayList<>(fromBridge(bridge.view(ship)));
        propulsion.apply(ship).ifPresent(solution -> conditions.addAll(fromPropulsion(solution)));
        for (ComponentRecord record : components.byCapability(ship, WeaponTypes.WEAPON_MOUNT)) {
            if (record.extension().orElse(null) instanceof WeaponExtension weapon
                    && overheated(weapon.state().alarmLevel())) {
                conditions.add(new ShipAlertCondition(ShipAlertKind.WEAPON_OVERHEATED,
                        Optional.of(ShipAlertSubject.component(record.key())), AlertLevel.WARNING));
            }
        }
        InterferenceBand band = Objects.requireNonNull(jamming.apply(ship), "band");
        if (band != InterferenceBand.NONE) {
            conditions.add(new ShipAlertCondition(ShipAlertKind.JAMMING_DETECTED, Optional.empty(),
                    band == InterferenceBand.LIGHT ? AlertLevel.CAUTION : AlertLevel.WARNING));
        }
        return List.copyOf(conditions);
    }

    /**
     * Renames Issue #19's derived alerts into the typed vocabulary.
     *
     * @param view the bridge alert view
     * @return one condition per entry
     */
    public static List<ShipAlertCondition> fromBridge(BridgeAlertView view) {
        Objects.requireNonNull(view, "view");
        List<ShipAlertCondition> conditions = new ArrayList<>(view.alerts().size());
        for (BridgeAlert alert : view.alerts()) {
            conditions.add(switch (alert.source()) {
                case THERMAL -> new ShipAlertCondition(
                        coolant(alert.causeKey()) ? ShipAlertKind.COOLANT_LOW : ShipAlertKind.REACTOR_WARNING,
                        alert.reactor().map(ShipAlertSubject::reactor), alert.level());
                case POWER -> new ShipAlertCondition(ShipAlertKind.REACTOR_OFFLINE,
                        alert.reactor().map(ShipAlertSubject::reactor), alert.level());
                case NETWORK_OVERLOAD -> new ShipAlertCondition(ShipAlertKind.POWER_OVERLOAD,
                        alert.network().map(ShipAlertSubject::network), alert.level());
                case SHIELDS -> new ShipAlertCondition(
                        COLLAPSE_KEY.equals(alert.causeKey())
                                ? ShipAlertKind.SHIELDS_COLLAPSED
                                : ShipAlertKind.SHIELD_FAULT,
                        alert.region().map(ShipAlertSubject::region), alert.level());
                case ATMOSPHERE -> new ShipAlertCondition(ShipAlertKind.DECOMPRESSION,
                        alert.atmosphereConnection().map(ShipAlertSubject::connection), alert.level());
                case HAZARD -> new ShipAlertCondition(ShipAlertKind.FIRE,
                        alert.hazardCell().map(ShipAlertSubject::cell), alert.level());
            });
        }
        return conditions;
    }

    /**
     * Thrust lost from each actuator a fault removed, critical when none is left.
     *
     * <p>{@code DISABLED} is a crew decision and {@code ALIGNMENT_EXCLUDED} is geometry against this
     * tick's demand; neither is a propulsion failure, so neither raises.
     *
     * @param solution one ship's committed solution
     * @return one condition per faulted actuator
     */
    public static List<ShipAlertCondition> fromPropulsion(PropulsionSolution solution) {
        Objects.requireNonNull(solution, "solution");
        boolean none = solution.feasibility().feasible().isEmpty();
        List<ShipAlertCondition> conditions = new ArrayList<>();
        for (Map.Entry<ComponentKey, ActuatorExclusionReason> excluded :
                solution.feasibility().exclusions().entrySet()) {
            if (faulted(excluded.getValue())) {
                conditions.add(new ShipAlertCondition(ShipAlertKind.PROPULSION_OFFLINE,
                        Optional.of(ShipAlertSubject.component(excluded.getKey())),
                        none ? AlertLevel.CRITICAL : AlertLevel.WARNING));
            }
        }
        return conditions;
    }

    private static boolean faulted(ActuatorExclusionReason reason) {
        return switch (reason) {
            case DESTROYED, INOPERATIVE, HEAT_LOCKED, POWER_STARVED -> true;
            case DISABLED, ALIGNMENT_EXCLUDED -> false;
        };
    }

    private static boolean overheated(ThermalAlarmLevel level) {
        return level == ThermalAlarmLevel.CRITICAL || level == ThermalAlarmLevel.DAMAGING;
    }

    private static boolean coolant(String causeKey) {
        return causeKey.equals(THERMAL_PREFIX + "coolant_exhausted")
                || causeKey.equals(THERMAL_PREFIX + "cooling_degraded");
    }
}

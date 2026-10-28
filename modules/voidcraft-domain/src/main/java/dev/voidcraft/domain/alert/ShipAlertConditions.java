package dev.voidcraft.domain.alert;

import dev.voidcraft.domain.bridge.BridgeAlertSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.condition.ShipConditionSystem;
import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.BridgeAlert;
import dev.voidcraft.model.bridge.BridgeAlertView;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.condition.ShipCondition;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Hands Issue #161's alert book the conditions true of a ship, read from ADR-0068's one
 * {@link ShipConditionSystem}.
 *
 * <p>Before ADR-0068 this class derived its own set, and the bridge readout derived another: the
 * two could, and did, disagree — a ship with every weapon destroyed read {@code NOMINAL} on the
 * Captain's display while the alert strip read {@code WARNING}. It now only renames: the causes of
 * the ship's one condition are the book's held conditions, so the book's held level is the
 * condition every other surface shows.
 *
 * <p>The two renaming rules Issue #161 introduced stay here, because they are the vocabulary's and
 * the derivation reuses them: {@link #fromBridge} (Issue #19's entries into typed kinds) and
 * {@link #fromPropulsion} (a committed solution's fault exclusions).
 */
@CalledOn(ThreadRole.GAME)
public final class ShipAlertConditions {

    private static final String THERMAL_PREFIX = "voidcraft:thermal.";
    private static final String COLLAPSE_KEY = "voidcraft:shields.collapse";

    private final Function<ShipKey, ShipCondition> conditions;
    private final Optional<ShipConditionSystem> system;

    /**
     * A reader over only Issue #161's original inputs — bridge alerts, propulsion, weapon heat and
     * jamming — derived afresh on every call. Kept for callers with no condition system to share.
     *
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
        this(new ShipConditionSystem(
                ShipConditionSystem.Sources.minimal(bridge, propulsion, components, jamming), () -> 0L)::derive,
                Optional.empty());
    }

    /**
     * The production reader: the one condition system every surface shares.
     *
     * @param conditions the ship condition system
     */
    public ShipAlertConditions(ShipConditionSystem conditions) {
        this(Objects.requireNonNull(conditions, "conditions")::current, Optional.of(conditions));
    }

    private ShipAlertConditions(Function<ShipKey, ShipCondition> conditions, Optional<ShipConditionSystem> system) {
        this.conditions = conditions;
        this.system = system;
    }

    /**
     * Forgets every ship not in the set, in the shared condition system.
     *
     * @param active the ships still simulated
     */
    public void retainOnly(java.util.Set<ShipKey> active) {
        system.ifPresent(shared -> shared.retainOnly(active));
    }

    /**
     * Every condition true of one ship now.
     *
     * @param ship the ship
     * @return its conditions, in no particular order
     */
    public List<ShipAlertCondition> of(ShipKey ship) {
        return condition(ship).causes();
    }

    /**
     * One ship's whole condition.
     *
     * @param ship the ship
     * @return the condition its causes came from
     */
    public ShipCondition condition(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return conditions.apply(ship);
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
            case DISABLED, ALIGNMENT_EXCLUDED, GRAVITY_HELD -> false;
        };
    }

    private static boolean coolant(String causeKey) {
        return causeKey.equals(THERMAL_PREFIX + "coolant_exhausted")
                || causeKey.equals(THERMAL_PREFIX + "cooling_degraded");
    }
}

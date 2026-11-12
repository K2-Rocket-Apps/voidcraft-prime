package dev.voidcraft.application.automation;

import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Map;
import java.util.Objects;

/**
 * One ship's own published state, read once per rule evaluation (ADR-0147 D3). Every field comes from a view a
 * system already publishes for the ship's consoles; none of it is another ship's truth.
 *
 * @param alerts each active alert kind and the tick it was last raised
 * @param condition the ship's one condition level
 * @param combat her authoritative combat status
 * @param shieldsRaised whether any shield face is raised
 * @param collapsedFaces how many shield faces are collapsed
 * @param lowestShieldPercent the weakest raised face's charge in percent; 100 when no face is raised
 * @param autopilot the autopilot's mode
 * @param engageAll whether ENGAGE ALL is fighting
 * @param returnFire whether return fire is answering
 * @param breached whether any compartment is breached
 * @param lowestPressurePercent the lowest compartment pressure, in percent of one atmosphere; 100 with none
 * @param lowestOxygenPercent the lowest compartment oxygen fraction, in percent; 100 with none
 * @param reactorAlarm the worst reactor thermal alarm
 * @param throttlePercent the Helm's throttle lever
 * @param lastHitTick the last tick another ship's fire hit her, or {@code Long.MIN_VALUE}
 */
public record AutomationSnapshot(
        Map<ShipAlertKind, Long> alerts,
        AlertLevel condition,
        ShipCombatStatus combat,
        boolean shieldsRaised,
        int collapsedFaces,
        int lowestShieldPercent,
        AutopilotMode autopilot,
        boolean engageAll,
        boolean returnFire,
        boolean breached,
        int lowestPressurePercent,
        int lowestOxygenPercent,
        ThermalAlarmLevel reactorAlarm,
        int throttlePercent,
        long lastHitTick) {

    /** A ship with nothing to report: what a test or an unreadable ship starts from. */
    public static final AutomationSnapshot QUIET = new AutomationSnapshot(Map.of(), AlertLevel.NOMINAL,
            ShipCombatStatus.OPERATIONAL, false, 0, 100, AutopilotMode.OFF, false, false, false, 100, 100,
            ThermalAlarmLevel.NOMINAL, 0, Long.MIN_VALUE);

    public AutomationSnapshot {
        alerts = Map.copyOf(Objects.requireNonNull(alerts, "alerts"));
        Objects.requireNonNull(condition, "condition");
        Objects.requireNonNull(combat, "combat");
        Objects.requireNonNull(autopilot, "autopilot");
        Objects.requireNonNull(reactorAlarm, "reactorAlarm");
    }
}

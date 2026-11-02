package dev.voidcraft.model.automation;

import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.viewscreen.ViewerRequest;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * What one argument of an automation trigger, condition or action may hold (ADR-0147 D4).
 *
 * <p>Every argument is a small integer within a closed range, so a rule is data, never code: there is no expression,
 * no variable and no text a server interprets. A value that names one of an existing enum's constants is that
 * constant's position in {@link #choices()}; the persistence codec stores such a value by the constant's name, so a
 * constant added to the enum later cannot change what a saved rule means.
 */
public enum AutomationValue {

    /** No argument. */
    NONE(List.of()),
    /** A percentage, 0 to 100. */
    PERCENT(0, 100, "%"),
    /** Yes or no. */
    BOOLEAN(List.of("no", "yes")),
    /** On or off. */
    ON_OFF(List.of("off", "on")),
    /**
     * An interval, 10 to 3,600 seconds: no shorter, so a timer rule can never trip the runaway limit of
     * {@value AutomationLimits#MAX_FIRINGS_PER_MINUTE} firings a minute.
     */
    SECONDS(10, 3600, "s"),
    /** One of the ship alert kinds ({@link ShipAlertKind}). */
    ALERT_KIND(names(ShipAlertKind.values())),
    /** A ship condition or alert level ({@link AlertLevel}). */
    ALERT_LEVEL(names(AlertLevel.values())),
    /** A combat status ({@link ShipCombatStatus}). */
    COMBAT_STATUS(names(ShipCombatStatus.values())),
    /** An autopilot mode ({@link AutopilotMode}). */
    AUTOPILOT_MODE(names(AutopilotMode.values())),
    /** A reactor thermal alarm level ({@link ThermalAlarmLevel}). */
    THERMAL_LEVEL(names(ThermalAlarmLevel.values())),
    /** Which power family the Helm's pips favour, or balance all three. */
    POWER_FAMILY(List.of("engines", "shields", "weapons", "balance")),
    /** How many pips the chosen family gets, 2 to 8. */
    PIPS(2, 8, " pips"),
    /** The autopilot orders that need no target: off, hold station, cruise ahead. */
    AUTOPILOT_ORDER(List.of("off", "hold", "cruise")),
    /** ENGAGE ALL off, on hostiles only, or weapons free. */
    ENGAGEMENT(List.of("disengage", "engage hostile", "engage weapons free")),
    /** A point-defense mode ({@link PointDefenseMode}). */
    POINT_DEFENSE_MODE(names(PointDefenseMode.values())),
    /** One shield face ({@link ShieldRegion}), or every face. */
    SHIELD_FACE(withAll(names(ShieldRegion.values()), "every face")),
    /** Which reactor: 0 for every reactor, else its number in the Engineering console's order. */
    REACTOR_SELECTION(0, 16, ""),
    /** What to ask of a reactor. */
    REACTOR_COMMAND(List.of("scram", "shutdown", "restart", "flush coolant", "output auto")),
    /** A breaker throw: open or close. */
    BREAKER_POSITION(List.of("open", "close")),
    /** A door order ({@link DoorControlCommand}). */
    DOOR_COMMAND(names(DoorControlCommand.values())),
    /** Which side of an airlock to cycle to ({@link AirlockSide}). */
    AIRLOCK_SIDE(names(AirlockSide.values())),
    /** A sensor array mode ({@link SensorMode}). */
    SENSOR_MODE(names(SensorMode.values())),
    /** What the main viewscreen shows ({@link ViewerRequest}). */
    VIEW(names(ViewerRequest.values()));

    private final int min;
    private final int max;
    private final String unit;
    private final List<String> choices;

    AutomationValue(List<String> choices) {
        this.min = 0;
        this.max = Math.max(0, choices.size() - 1);
        this.unit = "";
        this.choices = choices;
    }

    AutomationValue(int min, int max, String unit) {
        this.min = min;
        this.max = max;
        this.unit = unit;
        this.choices = List.of();
    }

    /** @return the smallest value */
    public int min() {
        return min;
    }

    /** @return the largest value */
    public int max() {
        return max;
    }

    /** @return the named choices, empty for a numeric range */
    public List<String> choices() {
        return choices;
    }

    /** @return whether this value is one of named choices rather than a number */
    public boolean named() {
        return !choices.isEmpty() || this == NONE;
    }

    /**
     * @param value a value
     * @return whether it is in range
     */
    public boolean admits(int value) {
        return this == NONE ? value == 0 : value >= min && value <= max;
    }

    /**
     * The words a player reads for one value.
     *
     * @param value a value in range
     * @return its label
     */
    public String label(int value) {
        if (this == NONE) {
            return "";
        }
        if (!choices.isEmpty()) {
            return value >= 0 && value < choices.size() ? choices.get(value) : "?";
        }
        if (this == REACTOR_SELECTION) {
            return value == 0 ? "every reactor" : "reactor " + value;
        }
        return value + unit;
    }

    /**
     * The value a label names, for the developer command and the persistence codec's names.
     *
     * @param label a label, case and underscores ignored
     * @return the value, empty when no choice is named so
     */
    public Optional<Integer> parse(String label) {
        String wanted = normalize(label);
        for (int index = 0; index < choices.size(); index++) {
            if (normalize(choices.get(index)).equals(wanted)) {
                return Optional.of(index);
            }
        }
        if (choices.isEmpty() && this != NONE) {
            try {
                int value = Integer.parseInt(wanted.replace("%", "").replace("s", "").trim());
                return admits(value) ? Optional.of(value) : Optional.empty();
            } catch (NumberFormatException notANumber) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    private static String normalize(String label) {
        return label.trim().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static List<String> names(Enum<?>[] constants) {
        List<String> names = new java.util.ArrayList<>(constants.length);
        for (Enum<?> constant : constants) {
            names.add(constant.name().toLowerCase(Locale.ROOT).replace('_', ' '));
        }
        return List.copyOf(names);
    }

    private static List<String> withAll(List<String> names, String all) {
        List<String> extended = new java.util.ArrayList<>(names);
        extended.add(all);
        return List.copyOf(extended);
    }
}

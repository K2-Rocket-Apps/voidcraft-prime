package dev.voidcraft.model.automation;

import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.power.PowerFamily;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.List;
import java.util.Map;

/**
 * The starter rules an Automation Console offers (ADR-0147 D8): ordinary rules made from the same vocabulary as any
 * other, which a crew adds and then edits like their own. Each is added switched off, so nothing starts acting until
 * a crew member has read it and switched it on.
 */
public final class AutomationTemplates {

    private static final Map<String, AutomationRule> TEMPLATES = Map.of(
            "shield-power", new AutomationRule(0, "Shields down: power", "Defence", false,
                    new AutomationTrigger(AutomationTriggerKind.SHIELD_FACE_COLLAPSED, 0), true, List.of(),
                    List.of(AutomationAction.of(AutomationActionKind.POWER_PIPS,
                            PowerFamily.SHIELDS.ordinal(), 8)), 10),
            "reactor-scram", new AutomationRule(0, "Reactor critical: scram", "Engineering", false,
                    new AutomationTrigger(AutomationTriggerKind.CONDITIONS_MET, 0), true,
                    List.of(new AutomationCondition(AutomationConditionKind.REACTOR_ALARM,
                            AutomationComparison.AT_LEAST, ThermalAlarmLevel.CRITICAL.ordinal())),
                    List.of(AutomationAction.of(AutomationActionKind.REACTOR, 0, 0)), 30),
            "breach-stop", new AutomationRule(0, "Hull breach: all stop", "Damage control", false,
                    new AutomationTrigger(AutomationTriggerKind.ALERT_RAISED,
                            ShipAlertKind.HULL_BREACH.ordinal()), true, List.of(),
                    List.of(AutomationAction.of(AutomationActionKind.ALL_STOP, 0, 0)), 30),
            "hit-engage", new AutomationRule(0, "Hit while idle: engage", "Defence", false,
                    new AutomationTrigger(AutomationTriggerKind.SHIP_HIT, 0), true,
                    List.of(new AutomationCondition(AutomationConditionKind.ENGAGE_ALL_RUNNING,
                            AutomationComparison.IS, 0)),
                    List.of(AutomationAction.of(AutomationActionKind.ENGAGE_ALL, 1, 0),
                            AutomationAction.of(AutomationActionKind.POINT_DEFENSE,
                                    PointDefenseMode.AUTO.ordinal(), 0)), 30),
            "red-alert-shields", new AutomationRule(0, "Critical: raise shields", "Defence", false,
                    new AutomationTrigger(AutomationTriggerKind.CONDITION_AT_LEAST,
                            AlertLevel.CRITICAL.ordinal()), true,
                    List.of(new AutomationCondition(AutomationConditionKind.SHIELDS_RAISED,
                            AutomationComparison.IS, 0)),
                    List.of(AutomationAction.of(AutomationActionKind.SHIELDS, 1, 0)), 10));

    private AutomationTemplates() {
    }

    /** @return every template's name, sorted */
    public static List<String> names() {
        return TEMPLATES.keySet().stream().sorted().toList();
    }

    /**
     * @param name a template's name
     * @return the template, a rule with id 0 switched off, or empty
     */
    public static java.util.Optional<AutomationRule> named(String name) {
        return java.util.Optional.ofNullable(TEMPLATES.get(name));
    }
}

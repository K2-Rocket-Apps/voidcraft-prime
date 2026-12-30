package dev.voidcraft.model.automation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0147's rule vocabulary: closed, bounded, and made only of commands the ship already has. */
class AutomationRuleTest {

    private static AutomationRule rule(int id, String name) {
        return new AutomationRule(id, name, "", true,
                new AutomationTrigger(AutomationTriggerKind.SHIELD_FACE_COLLAPSED, 0), true, List.of(),
                List.of(AutomationAction.of(AutomationActionKind.SHIELDS, 1, 0)), 5);
    }

    @Test
    @DisplayName("every action submits only registered command kinds, which a role it names may send")
    void actionsAreExistingCommands() {
        StationPermissions permissions = StationPermissions.standard();
        for (AutomationActionKind kind : AutomationActionKind.values()) {
            assertFalse(kind.roles().isEmpty(), kind + " names no role");
            for (StationCommandKind command : kind.commands()) {
                assertTrue(StationCommandKinds.registered().contains(command), kind + " sends " + command.id());
                boolean someRole = false;
                for (StationRole role : kind.roles()) {
                    someRole |= permissions.allows(role, command.domain());
                }
                assertTrue(someRole, kind + " names no role that may send " + command.id());
            }
            assertFalse(kind.commands().contains(StationCommandKinds.AUTOMATION_REQUEST_EDIT));
        }
    }

    @Test
    @DisplayName("no action reaches the flight stick, single-mount fire, designation, claims or the override")
    void excludedCommandsStayExcluded() {
        List<StationCommandKind> reachable = new ArrayList<>();
        for (AutomationActionKind kind : AutomationActionKind.values()) {
            reachable.addAll(kind.commands());
        }
        for (StationCommandKind excluded : List.of(StationCommandKinds.WEAPON_REQUEST_FIRE,
                StationCommandKinds.WEAPON_REQUEST_BANK_FIRE, StationCommandKinds.LAUNCHER_REQUEST_LAUNCH,
                StationCommandKinds.TARGETING_SELECT, StationCommandKinds.TARGETING_SET_TRACKS,
                StationCommandKinds.COMMAND_CLAIM_CONSOLE, StationCommandKinds.ATMOSPHERE_REQUEST_OVERRIDE,
                StationCommandKinds.TRACTOR_SELECT_TARGET)) {
            assertFalse(reachable.contains(excluded), excluded.id());
        }
    }

    @Test
    @DisplayName("arguments outside their range, and ordered comparisons on a choice, are refused")
    void boundsAreChecked() {
        assertThrows(IllegalArgumentException.class,
                () -> new AutomationTrigger(AutomationTriggerKind.EVERY_SECONDS, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new AutomationCondition(AutomationConditionKind.LOWEST_SHIELD_PERCENT,
                        AutomationComparison.BELOW, 101));
        assertThrows(IllegalArgumentException.class,
                () -> new AutomationCondition(AutomationConditionKind.COMBAT_STATUS, AutomationComparison.BELOW, 0));
        assertThrows(IllegalArgumentException.class,
                () -> AutomationAction.of(AutomationActionKind.POWER_PIPS, 0, 9));
        assertThrows(IllegalArgumentException.class, () -> AutomationAction.of(AutomationActionKind.DOOR, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new AutomationAction(AutomationActionKind.SHIELDS, 1, 0,
                Optional.of(new BlockCell(0, 0, 0))));
    }

    @Test
    @DisplayName("a rule is bounded: a name, at least one action, a cooldown, and a condition when it waits on them")
    void ruleBounds() {
        assertThrows(IllegalArgumentException.class, () -> rule(1, ""));
        assertThrows(IllegalArgumentException.class, () -> rule(1, "x".repeat(AutomationLimits.MAX_NAME + 1)));
        assertThrows(IllegalArgumentException.class, () -> rule(1, "tab\there"));
        assertThrows(IllegalArgumentException.class, () -> new AutomationRule(1, "a", "", true,
                new AutomationTrigger(AutomationTriggerKind.MANUAL, 0), true, List.of(), List.of(), 5));
        assertThrows(IllegalArgumentException.class, () -> new AutomationRule(1, "a", "", true,
                new AutomationTrigger(AutomationTriggerKind.MANUAL, 0), true, List.of(),
                List.of(AutomationAction.of(AutomationActionKind.ALL_STOP, 0, 0)), 0));
        assertThrows(IllegalArgumentException.class, () -> new AutomationRule(1, "a", "", true,
                new AutomationTrigger(AutomationTriggerKind.CONDITIONS_MET, 0), true, List.of(),
                List.of(AutomationAction.of(AutomationActionKind.ALL_STOP, 0, 0)), 5));
    }

    @Test
    @DisplayName("a rule reads as one sentence")
    void describesItself() {
        AutomationRule rule = new AutomationRule(1, "Breach", "", true,
                new AutomationTrigger(AutomationTriggerKind.SHIELD_FACE_COLLAPSED, 0), true,
                List.of(new AutomationCondition(AutomationConditionKind.LOWEST_SHIELD_PERCENT,
                        AutomationComparison.BELOW, 25),
                        new AutomationCondition(AutomationConditionKind.ENGAGE_ALL_RUNNING,
                                AutomationComparison.IS, 0)),
                List.of(AutomationAction.of(AutomationActionKind.POWER_PIPS, 1, 8),
                        new AutomationAction(AutomationActionKind.DOOR, 2, 0, Optional.of(new BlockCell(3, -1, 7)))),
                5);
        assertEquals("When a shield face collapses, if weakest shield face below 25% and not (ENGAGE ALL is running),"
                + " set power pips: shields 8 pips, then set the door at 3 -1 7 to automatic.", rule.describe());
        assertEquals("set power pips: balance", AutomationAction.of(AutomationActionKind.POWER_PIPS, 3, 2)
                .describe());
    }

    @Test
    @DisplayName("a rule set numbers new rules, refuses a full ship, moves, deletes and switches")
    void ruleSetEdits() {
        AutomationRuleSet set = AutomationRuleSet.EMPTY;
        for (int index = 0; index < AutomationLimits.MAX_RULES; index++) {
            set = set.save(rule(0, "r" + index)).orElseThrow();
        }
        assertEquals(AutomationLimits.MAX_RULES, set.rules().size());
        assertEquals(List.of(1, 2), set.rules().subList(0, 2).stream().map(AutomationRule::id).toList());
        assertTrue(set.save(rule(0, "one too many")).isEmpty());
        assertTrue(set.save(rule(99, "unknown")).isEmpty());
        AutomationRuleSet moved = set.move(3, -10).orElseThrow();
        assertEquals(3, moved.rules().get(0).id());
        assertEquals(set.revision() + 1, moved.revision());
        AutomationRuleSet deleted = moved.delete(3).orElseThrow();
        assertTrue(deleted.rule(3).isEmpty());
        assertFalse(deleted.enable(1, false).orElseThrow().rule(1).orElseThrow().enabled());
        AutomationRuleSet off = AutomationRuleSet.EMPTY.withSwitch(AutomationSwitch.RETURN_FIRE, false);
        assertFalse(off.switches().on(AutomationSwitch.RETURN_FIRE));
        assertTrue(off.switches().on(AutomationSwitch.COURSE_KEEPER));
        assertFalse(off.isEmpty());
        assertTrue(off.withSwitch(AutomationSwitch.RETURN_FIRE, true).isEmpty());
    }

    @Test
    @DisplayName("following through warp: on for a pursuit and off for ENGAGE ALL until her crew say otherwise")
    void warpFollowSwitchesHaveTheirOwnDefaults() {
        ShipAutomationSwitches fresh = ShipAutomationSwitches.DEFAULT;
        assertTrue(fresh.on(AutomationSwitch.WARP_FOLLOW_PURSUIT), "PURSUE follows through warp unless switched off");
        assertFalse(fresh.on(AutomationSwitch.WARP_FOLLOW_ENGAGE), "ENGAGE ALL stays out of warp unless switched on");
        assertTrue(AutomationSwitch.RETURN_FIRE.defaultOn());
        assertFalse(AutomationSwitch.WARP_FOLLOW_ENGAGE.defaultOn());
        ShipAutomationSwitches engage = fresh.with(AutomationSwitch.WARP_FOLLOW_ENGAGE, true);
        assertTrue(engage.on(AutomationSwitch.WARP_FOLLOW_ENGAGE));
        assertEquals(java.util.Set.of(AutomationSwitch.WARP_FOLLOW_ENGAGE), engage.changed(),
                "only what her crew set away from its default is kept");
        assertEquals(ShipAutomationSwitches.DEFAULT, engage.with(AutomationSwitch.WARP_FOLLOW_ENGAGE, false));
        ShipAutomationSwitches pursuitOff = fresh.with(AutomationSwitch.WARP_FOLLOW_PURSUIT, false);
        assertFalse(pursuitOff.on(AutomationSwitch.WARP_FOLLOW_PURSUIT));
        AutomationRuleSet set = AutomationRuleSet.EMPTY.withSwitch(AutomationSwitch.WARP_FOLLOW_ENGAGE, true);
        assertFalse(set.isEmpty(), "a switch set away from its default is kept on disk");
        assertTrue(set.withSwitch(AutomationSwitch.WARP_FOLLOW_ENGAGE, false).isEmpty());
    }

    @Test
    @DisplayName("templates are valid rules, added switched off")
    void templates() {
        assertFalse(AutomationTemplates.names().isEmpty());
        for (String name : AutomationTemplates.names()) {
            AutomationRule template = AutomationTemplates.named(name).orElseThrow();
            assertEquals(0, template.id());
            assertFalse(template.enabled(), name);
        }
    }

    @Test
    @DisplayName("named values parse back from their labels")
    void labelsParse() {
        for (AutomationValue value : AutomationValue.values()) {
            for (int index = value.min(); value.named() && index <= value.max() && value != AutomationValue.NONE;
                    index++) {
                assertEquals(Optional.of(index), value.parse(value.label(index)), value + " " + index);
            }
        }
        assertEquals(Optional.of(40), AutomationValue.PERCENT.parse("40"));
        assertEquals(Optional.empty(), AutomationValue.PERCENT.parse("140"));
    }
}

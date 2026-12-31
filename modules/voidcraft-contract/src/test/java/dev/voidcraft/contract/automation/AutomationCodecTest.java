package dev.voidcraft.contract.automation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.automation.AutomationAction;
import dev.voidcraft.model.automation.AutomationActionKind;
import dev.voidcraft.model.automation.AutomationComparison;
import dev.voidcraft.model.automation.AutomationCondition;
import dev.voidcraft.model.automation.AutomationConditionKind;
import dev.voidcraft.model.automation.AutomationEdit;
import dev.voidcraft.model.automation.AutomationLimits;
import dev.voidcraft.model.automation.AutomationRule;
import dev.voidcraft.model.automation.AutomationRuleState;
import dev.voidcraft.model.automation.AutomationSwitch;
import dev.voidcraft.model.automation.AutomationTrigger;
import dev.voidcraft.model.automation.AutomationTriggerKind;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0147's bytes: every edit and a full view round-trip, and hostile bytes are refused. */
class AutomationCodecTest {

    static AutomationRule fullRule(int id) {
        List<AutomationCondition> conditions = new ArrayList<>();
        for (int index = 0; index < AutomationLimits.MAX_CONDITIONS; index++) {
            conditions.add(new AutomationCondition(AutomationConditionKind.ALERT_ACTIVE, AutomationComparison.IS_NOT,
                    index));
        }
        List<AutomationAction> actions = new ArrayList<>();
        for (int index = 0; index < AutomationLimits.MAX_ACTIONS - 1; index++) {
            actions.add(AutomationAction.of(AutomationActionKind.POWER_PIPS, 1, 2 + index));
        }
        actions.add(new AutomationAction(AutomationActionKind.DOOR, 2, 0,
                Optional.of(new BlockCell(-12_000_000, 64, 12_000_123))));
        return new AutomationRule(id, "x".repeat(AutomationLimits.MAX_NAME), "g".repeat(AutomationLimits.MAX_GROUP),
                true, new AutomationTrigger(AutomationTriggerKind.EVERY_SECONDS, 3600), false, conditions, actions,
                AutomationLimits.MAX_COOLDOWN_SECONDS);
    }

    @Test
    @DisplayName("every edit round-trips")
    void editsRoundTrip() {
        for (AutomationEdit edit : List.of(new AutomationEdit.SaveRule(7L, fullRule(0)),
                new AutomationEdit.DeleteRule(3L, 4), new AutomationEdit.MoveRule(2L, 5, -3),
                new AutomationEdit.EnableRule(9, false), new AutomationEdit.RunRule(2),
                new AutomationEdit.SetSwitch(AutomationSwitch.RETURN_FIRE, false),
                new AutomationEdit.RunAction(AutomationAction.of(AutomationActionKind.ENGAGE_ALL, 2, 0)))) {
            assertEquals(edit, AutomationCodec.decodeEdit(AutomationCodec.encodeEdit(edit)));
        }
    }

    @Test
    @DisplayName("a full ship's view fits in its limit and round-trips")
    void fullViewFits() {
        List<AutomationConsoleView.RuleRow> rules = new ArrayList<>();
        for (int id = 1; id <= AutomationLimits.MAX_RULES; id++) {
            rules.add(new AutomationConsoleView.RuleRow(fullRule(id), AutomationRuleState.BLOCKED, "r".repeat(200),
                    123L, 4));
        }
        List<String> journal = new ArrayList<>();
        for (int index = 0; index < AutomationConsoleView.MAX_JOURNAL; index++) {
            journal.add("j".repeat(AutomationConsoleView.MAX_LINE));
        }
        AutomationConsoleView view = new AutomationConsoleView(5L, 99L, true,
                List.of(new AutomationConsoleView.SwitchRow(AutomationSwitch.RETURN_FIRE, false)),
                List.of(new AutomationConsoleView.SystemRow("ENGAGE ALL", AutomationConsoleView.Lamp.ACTIVE, "on",
                        "fighting")), rules, journal,
                List.of(new AutomationConsoleView.CellRow(AutomationActionKind.BREAKER, new BlockCell(1, 2, 3))));
        byte[] bytes = AutomationCodec.encodeView(view);
        assertTrue(bytes.length <= AutomationCodec.MAX_VIEW_BYTES, "view is " + bytes.length + " bytes");
        AutomationConsoleView decoded = AutomationCodec.decodeView(bytes);
        assertEquals(view.rules(), decoded.rules());
        assertEquals(AutomationConsoleView.MAX_LINE, decoded.rules().get(0).reason().length());
    }

    @Test
    @DisplayName("hostile bytes are refused: wrong version, unknown names, out-of-range values, trailing bytes")
    void hostileBytesRefused() {
        byte[] good = AutomationCodec.encodeEdit(new AutomationEdit.SaveRule(1L, fullRule(0)));
        byte[] wrongVersion = good.clone();
        wrongVersion[0] = 9;
        assertThrows(IllegalArgumentException.class, () -> AutomationCodec.decodeEdit(wrongVersion));
        byte[] trailing = java.util.Arrays.copyOf(good, good.length + 1);
        assertThrows(IllegalArgumentException.class, () -> AutomationCodec.decodeEdit(trailing));
        byte[] truncated = java.util.Arrays.copyOf(good, good.length - 3);
        assertThrows(IllegalArgumentException.class, () -> AutomationCodec.decodeEdit(truncated));
        assertThrows(IllegalArgumentException.class, () -> AutomationCodec.decodeEdit(new byte[] {1, 42}));
        assertThrows(IllegalArgumentException.class,
                () -> AutomationCodec.decodeEdit(new byte[AutomationCodec.MAX_EDIT_BYTES + 1]));
        byte[] badTrigger = new byte[] {1, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 'a', 0, 0, 1, 99};
        assertThrows(IllegalArgumentException.class, () -> AutomationCodec.decodeEdit(badTrigger));
    }

    @Test
    @DisplayName("a saved rule names its enums, so a constant this build lacks is refused, not misread")
    void savedRulesByName() throws Exception {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(bytes)) {
            AutomationCodec.writeRule(out, fullRule(3));
        }
        java.io.DataInputStream same = new java.io.DataInputStream(new java.io.ByteArrayInputStream(
                bytes.toByteArray()));
        assertEquals(fullRule(3), AutomationCodec.readRule(same));
        String encoded = new String(bytes.toByteArray(), java.nio.charset.StandardCharsets.ISO_8859_1);
        byte[] renamed = encoded.replace("EVERY_SECONDS", "EVERY_SECONDZ")
                .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        assertThrows(IllegalArgumentException.class, () -> AutomationCodec.readRule(new java.io.DataInputStream(
                new java.io.ByteArrayInputStream(renamed))));
    }

    @Test
    @DisplayName("a switch is kept as set away from its default: an ENGAGE ALL follow switched on round-trips")
    void switchesSetAwayFromTheirDefaultRoundTrip() throws java.io.IOException {
        dev.voidcraft.model.automation.AutomationRuleSet set = dev.voidcraft.model.automation.AutomationRuleSet.EMPTY
                .withSwitch(AutomationSwitch.WARP_FOLLOW_ENGAGE, true)
                .withSwitch(AutomationSwitch.RETURN_FIRE, false);
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        AutomationCodec.writeRuleSet(new java.io.DataOutputStream(bytes), set);
        dev.voidcraft.model.automation.AutomationRuleSet back = AutomationCodec.readRuleSet(
                new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray())));
        assertEquals(set, back);
        assertTrue(back.switches().on(AutomationSwitch.WARP_FOLLOW_ENGAGE));
        assertTrue(back.switches().on(AutomationSwitch.WARP_FOLLOW_PURSUIT));
        assertFalse(back.switches().on(AutomationSwitch.RETURN_FIRE));
    }
}

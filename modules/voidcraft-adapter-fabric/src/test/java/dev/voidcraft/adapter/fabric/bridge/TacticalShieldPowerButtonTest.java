package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * The Tactical console's shield OFF and ON keys are two button ids of their own, each an explicit
 * desired state aimed at the ship itself.
 */
class TacticalShieldPowerButtonTest {

    @Test
    @DisplayName("id 74 commands the shield off and id 75 on, at the ship itself, and no other id commands either")
    void eachKeyCommandsItsOwnStateAndNothingElseDoes() {
        // Literal ids: these are the numbers a console actually sends.
        List<Executable> checks = new ArrayList<>();
        checks.add(() -> assertEquals(Optional.of(press(false)), TacticalShieldPowerButtons.pressFor(74)));
        checks.add(() -> assertEquals(Optional.of(press(true)), TacticalShieldPowerButtons.pressFor(75)));
        checks.add(() -> assertEquals(74, BridgeStationBlockEntity.BUTTON_TACTICAL_SHIELD_OFF));
        checks.add(() -> assertEquals(75, BridgeStationBlockEntity.BUTTON_TACTICAL_SHIELD_ON));
        List<Integer> others = new ArrayList<>(List.of(Integer.MIN_VALUE, Integer.MAX_VALUE));
        for (int id = Byte.MIN_VALUE; id <= Byte.MAX_VALUE; id++) {
            if (id != 74 && id != 75) {
                others.add(id);
            }
        }
        for (int id : others) {
            checks.add(() -> assertEquals(Optional.empty(), TacticalShieldPowerButtons.pressFor(id),
                    "button " + id + " is not a shield power key"));
        }
        assertAll(checks);
    }

    @Test
    @DisplayName("the colour mapping does not claim the shield power keys")
    void colourKeysLeaveThePowerKeysAlone() {
        assertEquals(Optional.empty(), TacticalShieldColourButtons.pressFor(74));
        assertEquals(Optional.empty(), TacticalShieldColourButtons.pressFor(75));
    }

    private static TacticalFirePresets.Submit press(boolean enabled) {
        return new TacticalFirePresets.Submit(
                StationCommandKinds.SHIELD_SET_ENABLED,
                CommandTarget.NONE,
                new CommandPayload.ShieldEnabledPayload(enabled));
    }
}

package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * ADR-0063 D13: the Tactical console's shield colour presses are four button ids of their own. A
 * press is a vanilla menu button id and nothing else, so an id shared with another Tactical control
 * would silently fire the wrong command.
 */
class TacticalShieldColourButtonTest {

    @Test
    @DisplayName("each colour has its own Tactical button id, clear of every other Tactical control")
    void colourIdsAreTheirOwn() {
        Set<Integer> others = new HashSet<>();
        for (int offset = 0; offset < ShieldRegion.values().length * 2; offset++) {
            others.add(BridgeStationBlockEntity.BUTTON_TACTICAL_OVERCHARGE_BASE + offset);
        }
        others.addAll(Set.of(
                BridgeStationBlockEntity.BUTTON_TACTICAL_WEAPON_FIRE,
                BridgeStationBlockEntity.BUTTON_TACTICAL_LAUNCHER_FIRE,
                BridgeStationBlockEntity.BUTTON_TACTICAL_POINT_DEFENSE_OFF,
                BridgeStationBlockEntity.BUTTON_TACTICAL_POINT_DEFENSE_AUTO,
                BridgeStationBlockEntity.BUTTON_TACTICAL_POINT_DEFENSE_MANUAL,
                BridgeStationBlockEntity.BUTTON_TACTICAL_DESIGNATE_NEXT,
                BridgeStationBlockEntity.BUTTON_TACTICAL_RELEASE_TARGET));
        Set<Integer> colours = new HashSet<>();
        for (ShieldColour colour : ShieldColour.values()) {
            int id = BridgeStationBlockEntity.BUTTON_TACTICAL_SHIELD_COLOUR_BASE + colour.wireId();
            assertTrue(colours.add(id), colour + " shares an id with another colour");
            assertTrue(!others.contains(id), colour + "'s id " + id + " is another Tactical control's");
            assertTrue(id <= Byte.MAX_VALUE, "vanilla sends a menu button id as one signed byte");
            assertEquals(colour, ShieldColour.fromWire(id - BridgeStationBlockEntity.BUTTON_TACTICAL_SHIELD_COLOUR_BASE)
                    .orElseThrow(), "the server reads back the colour the console meant");
        }
        assertTrue(ShieldColour.fromWire(ShieldColour.values().length).isEmpty(),
                "the id after the last colour names nothing, so it cannot be mistaken for one");
    }

    @Test
    @DisplayName("ids 70..73 each command their own colour at the ship itself, and no other id commands one")
    void eachKeyCommandsItsOwnColourAndNothingElseDoes() {
        // Literal ids, not BASE + wireId(): these are the numbers a console actually sends, and the
        // arithmetic is exactly what a wrong mapping would share with a test that recomputed it.
        Map<Integer, ShieldColour> keys = Map.of(
                70, ShieldColour.BLUE,
                71, ShieldColour.GREEN,
                72, ShieldColour.AMBER,
                73, ShieldColour.VIOLET);
        List<Executable> checks = new ArrayList<>();
        keys.forEach((id, colour) -> checks.add(() -> assertEquals(
                Optional.of(new TacticalFirePresets.Submit(
                        StationCommandKinds.SHIELD_SET_COLOUR,
                        CommandTarget.NONE,
                        new CommandPayload.ShieldColourPayload(colour))),
                TacticalShieldColourButtons.pressFor(id),
                "button " + id + " must command " + colour)));
        // Every id vanilla can send as a menu button, plus the ends of int for the subtraction.
        List<Integer> others = new ArrayList<>(List.of(Integer.MIN_VALUE, Integer.MAX_VALUE));
        for (int id = Byte.MIN_VALUE; id <= Byte.MAX_VALUE; id++) {
            if (!keys.containsKey(id)) {
                others.add(id);
            }
        }
        for (int id : others) {
            checks.add(() -> assertEquals(Optional.empty(), TacticalShieldColourButtons.pressFor(id),
                    "button " + id + " is not a colour key and must not command a colour"));
        }
        assertAll(checks);
    }
}

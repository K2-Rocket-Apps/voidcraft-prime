package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.viewscreen.ViewerRequest;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0078 D3: the viewer's controls are one set of vanilla menu button ids, the same on every console.
 * They travel as a signed byte, so they must stay at or under 127, and they must not collide with any
 * console's own ids, because {@code BridgeStationBlockEntity.handleButton} reads them first.
 */
class ViewerButtonsTest {

    @Test
    @DisplayName("the ids are pinned: FWD 110 through RESET 121")
    void idsArePinned() {
        Map<ViewerRequest, Integer> expected = new LinkedHashMap<>();
        expected.put(ViewerRequest.SHOW_FWD, 110);
        expected.put(ViewerRequest.SHOW_AFT, 111);
        expected.put(ViewerRequest.SHOW_PORT, 112);
        expected.put(ViewerRequest.SHOW_STBD, 113);
        expected.put(ViewerRequest.SHOW_UP, 114);
        expected.put(ViewerRequest.SHOW_DOWN, 115);
        expected.put(ViewerRequest.SHOW_CHASE, 116);
        expected.put(ViewerRequest.TRACK_ON, 117);
        expected.put(ViewerRequest.TRACK_OFF, 118);
        expected.put(ViewerRequest.ZOOM_IN, 119);
        expected.put(ViewerRequest.ZOOM_OUT, 120);
        expected.put(ViewerRequest.RESET, 121);
        assertEquals(ViewerRequest.values().length, expected.size());
        expected.forEach((request, id) -> {
            assertEquals(id, ViewerButtons.idOf(request), request.name());
            assertEquals(Optional.of(request), ViewerButtons.requestOf(id));
        });
        assertEquals(121, ViewerButtons.LAST);
    }

    @Test
    @DisplayName("every id fits the signed byte vanilla's button packet carries")
    void idsFitASignedByte() {
        for (ViewerRequest request : ViewerRequest.values()) {
            int id = ViewerButtons.idOf(request);
            assertEquals(id, (int) (byte) id, request + " survives the packet's byte");
        }
        assertEquals(Optional.empty(), ViewerButtons.requestOf(ViewerButtons.BASE - 1));
        assertEquals(Optional.empty(), ViewerButtons.requestOf(ViewerButtons.LAST + 1));
    }

    @Test
    @DisplayName("no console's own button id or slot range reaches the viewer's ids")
    void noConsoleIdCollides() throws IllegalAccessException {
        int highest = 0;
        for (Field field : BridgeStationBlockEntity.class.getFields()) {
            if (field.getName().startsWith("BUTTON_") && field.getType() == int.class
                    && Modifier.isStatic(field.getModifiers())) {
                highest = Math.max(highest, field.getInt(null));
            }
        }
        // Tactical's ENGAGE ALL key (ADR-0087) is the highest, just above Engineering and Science's
        // selection keys (Issue #272); Tactical's bank keys are negative (TacticalButtonIdTest) but for
        // PHASERS (ADR-0090), which sits between ENGAGE ALL and the viewer's ids.
        assertEquals(BridgeStationBlockEntity.BUTTON_TACTICAL_ENGAGE_ALL, highest, "the highest declared id");
        assertTrue(TacticalBankButtons.PHASERS > highest && TacticalBankButtons.PHASERS < ViewerButtons.BASE,
                "PHASERS is " + TacticalBankButtons.PHASERS);
        assertEquals(BridgeStationBlockEntity.BUTTON_APPLY_ALL + 1,
                BridgeStationBlockEntity.BUTTON_TACTICAL_ENGAGE_ALL);
        int weaponSlotsEnd = BridgeStationBlockEntity.BUTTON_TACTICAL_WEAPON_SLOT_BASE
                + BridgeStationBlockEntity.TACTICAL_WEAPON_SLOTS;
        int launcherSlotsEnd = BridgeStationBlockEntity.BUTTON_TACTICAL_LAUNCHER_SLOT_BASE
                + BridgeStationBlockEntity.TACTICAL_LAUNCHER_SLOTS;
        assertTrue(weaponSlotsEnd <= BridgeStationBlockEntity.BUTTON_TACTICAL_LAUNCHER_SLOT_BASE);
        assertTrue(launcherSlotsEnd <= ViewerButtons.BASE, "the launcher slots end at " + launcherSlotsEnd);
        assertTrue(highest < ViewerButtons.BASE, "role ids stop at " + highest);
        for (int id = ViewerButtons.BASE; id <= ViewerButtons.LAST; id++) {
            assertTrue(HelmManeuvers.forButton(id).isEmpty(), "Helm reads " + id + " as a maneuver");
        }
    }
}

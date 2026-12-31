package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorEmitterSwitch;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Tractor v2's Operations keys: each id is one press, and none meets another Operations key. */
class OperationsGroupButtonsTest {

    private static final ShipKey SHIP = TractorPresetsTest.SHIP;
    private static final SessionKey SESSION = new SessionKey(31L, 1L);

    private static TacticalFirePresets.Press press(TractorPresetsTest.Stub source, int id, int offset) {
        return OperationsGroupButtons.pressFor(id, source, SESSION, SHIP, StationRoles.OPERATIONS, offset)
                .orElseThrow(() -> new AssertionError(id + " is not a key"));
    }

    private static TractorPresetsTest.Stub ship(long... emitters) {
        TractorPresetsTest.Stub source = new TractorPresetsTest.Stub();
        source.emitters = java.util.Arrays.stream(emitters).boxed().toList();
        source.designated = Optional.of(new ShipKey(12L));
        return source;
    }

    @Test
    @DisplayName("the ids are 60 to 105, signed bytes, and meet no master, designation, viewer, page or emitter key")
    void theIdsAreTheirOwn() {
        assertEquals(60, OperationsGroupButtons.FIRST);
        assertEquals(105, OperationsGroupButtons.LAST);
        Set<Integer> seen = new HashSet<>();
        for (TractorMode mode : OperationsGroupButtons.GROUP_MODES) {
            seen.add(OperationsGroupButtons.groupId(mode));
        }
        for (TractorAutoLevel level : TractorAutoLevel.values()) {
            seen.add(OperationsGroupButtons.levelId(level));
        }
        for (TractorEmitterSwitch which : TractorEmitterSwitch.values()) {
            for (boolean on : new boolean[] {false, true}) {
                seen.add(OperationsGroupButtons.shipSwitchId(which, on));
                seen.add(OperationsGroupButtons.rowSwitchId(0, which, on));
                seen.add(OperationsGroupButtons.rowSwitchId(1, which, on));
            }
        }
        for (TractorMode mode : OperationsGroupButtons.CATCH_MODES) {
            seen.add(OperationsGroupButtons.catchId(mode));
        }
        for (int place = 1; place <= 8; place++) {
            seen.add(OperationsGroupButtons.uncatchId(place));
        }
        assertEquals(46, seen.size(), "every key its own id");
        for (int id = OperationsGroupButtons.FIRST; id <= OperationsGroupButtons.LAST; id++) {
            assertTrue(seen.contains(id), id + " is unused");
            assertTrue(id <= Byte.MAX_VALUE);
            assertFalse(OperationsMasterButtons.modeOf(id).isPresent(), id + " is a master key");
            assertFalse(TacticalTractorButtons.keyOf(id).isPresent(), id + " is a per-emitter key");
            assertFalse(ViewerButtons.requestOf(id).isPresent(), id + " is a viewer key");
            assertTrue(id != BridgeStationBlockEntity.BUTTON_TACTICAL_DESIGNATE_NEXT
                    && id != BridgeStationBlockEntity.BUTTON_TACTICAL_RELEASE_TARGET
                    && id != OperationsConsoleMenu.BUTTON_NEXT_EMITTERS, id + " is another Operations key");
        }
        assertFalse(OperationsGroupButtons.pressFor(OperationsMasterButtons.FIRST, ship(40L), SESSION, SHIP,
                StationRoles.OPERATIONS, 0).isPresent());
    }

    @Test
    @DisplayName("a group key engages or releases the designated hull; with no designation it is refused by name")
    void groupKeys() {
        assertEquals(new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_GROUP, new CommandTarget.OnShip(SHIP),
                new CommandPayload.TractorModePayload(TractorMode.TOW, TractorAim.DESIGNATED)),
                press(ship(40L), OperationsGroupButtons.groupId(TractorMode.TOW), 0));
        assertEquals(new CommandPayload.TractorModePayload(TractorMode.RELEASE, TractorAim.DESIGNATED),
                ((TacticalFirePresets.Submit) press(ship(40L), OperationsGroupButtons.groupId(TractorMode.RELEASE),
                        0)).payload());
        TractorPresetsTest.Stub blind = ship(40L);
        blind.designated = Optional.empty();
        assertEquals(new TacticalFirePresets.Refused(TractorPresets.NO_TRACTOR_DESIGNATION),
                press(blind, OperationsGroupButtons.groupId(TractorMode.HOLD), 0));
        assertEquals(new TacticalFirePresets.Refused(TractorPresets.NO_TRACTOR_EMITTER),
                press(ship(), OperationsGroupButtons.groupId(TractorMode.HOLD), 0));
    }

    @Test
    @DisplayName("level, every-emitter and shown-emitter switches, and the catch list each press their own command")
    void levelSwitchesAndCatchList() {
        assertEquals(new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_SET_AUTO_LEVEL,
                new CommandTarget.OnShip(SHIP),
                new CommandPayload.TractorAutoLevelPayload(TractorAutoLevel.AUTO_CATCH)),
                press(ship(40L), OperationsGroupButtons.levelId(TractorAutoLevel.AUTO_CATCH), 0));
        assertEquals(new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_SET_SWITCH,
                new CommandTarget.OnShip(SHIP),
                new CommandPayload.TractorSwitchPayload(TractorEmitterSwitch.STAY_ARMED, true)),
                press(ship(40L), OperationsGroupButtons.shipSwitchId(TractorEmitterSwitch.STAY_ARMED, true), 0));
        TractorPresetsTest.Stub four = ship(40L, 41L, 42L, 43L);
        assertEquals(new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_SET_SWITCH,
                new CommandTarget.OnComponent(new ComponentKey(43L)),
                new CommandPayload.TractorSwitchPayload(TractorEmitterSwitch.POWER, false)),
                press(four, OperationsGroupButtons.rowSwitchId(1, TractorEmitterSwitch.POWER, false), 2),
                "row 1 on the second page is T4");
        assertEquals(new TacticalFirePresets.Refused(TractorPresets.NO_TRACTOR_EMITTER),
                press(ship(40L), OperationsGroupButtons.rowSwitchId(1, TractorEmitterSwitch.ARM, true), 0));
        assertEquals(new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_AUTO_CATCH,
                new CommandTarget.OnShip(SHIP), new CommandPayload.TractorAutoCatchPayload(
                        CommandPayload.TractorAutoCatchPayload.DESIGNATED, 0, Optional.of(TractorMode.DOCK))),
                press(ship(40L), OperationsGroupButtons.catchId(TractorMode.DOCK), 0));
        assertEquals(new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_AUTO_CATCH,
                new CommandTarget.OnShip(SHIP), new CommandPayload.TractorAutoCatchPayload(0L, 8, Optional.empty())),
                press(ship(40L), OperationsGroupButtons.uncatchId(8), 0));
    }
}

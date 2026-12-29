package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.HullArea;
import dev.voidcraft.model.targeting.TargetSystem;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan 3.1 (ADR-0191): what each aim key on the Tactical Target page and the Science MARK keys select, worked out
 * on the server from the seat's own designation and analysis. A key's id is all the server reads.
 */
class TacticalAimButtonsTest {

    @Test
    void wholeShipNeedsASeparateDestructionPressAndGuessesAreRefused() {
        var ship = new AimSpec.Salvo(AimSpec.Salvo.SHIP);
        assertEquals(ship, aimAfter(TacticalAimButtons.WHOLE, AimSpec.centre()));
        var held = new BridgeStatusSource.AimState(77L, ship, List.of(0, 2, 5));
        assertTrue(TacticalAimButtons.press(TacticalAimButtons.DESTROY, Optional.of(held)).isEmpty());
        assertTrue(TacticalAimButtons.press(110, Optional.of(held)).isEmpty());
        assertEquals(new AimSpec.Salvo(AimSpec.Salvo.SHIP | AimSpec.Salvo.DESTROY),
                aimAfter(TacticalAimButtons.CONFIRM_DESTROY, ship));
    }

    private static final BridgeStatusSource.AimState HELD = new BridgeStatusSource.AimState(
            77L, AimSpec.centre(), List.of(0, 2, 5));

    @Test
    @DisplayName("every aim key is its own id, inside one signed byte")
    void idsAreDistinctBytes() {
        List<Integer> ids = TacticalAimButtons.ids();
        assertEquals(ids.size(), new HashSet<>(ids).size());
        for (int id : ids) {
            assertTrue(id < 110 || id > 121, "reserved by the main viewer " + id);
        }
        assertEquals(1 + TargetSystem.values().length + HullArea.values().length + 3 + 14, ids.size());
        for (int id : ids) {
            assertTrue(id >= Byte.MIN_VALUE && id <= Byte.MAX_VALUE, "id " + id);
        }
    }

    @Test
    @DisplayName("a system, area, centre or mark key aims the designated contact at it")
    void fixedKeysAim() {
        for (TargetSystem system : TargetSystem.values()) {
            assertEquals(Optional.of(new TacticalAimButtons.Press(77L, new AimSpec.SystemClass(system))),
                    TacticalAimButtons.press(TacticalAimButtons.system(system), Optional.of(HELD)));
        }
        for (HullArea area : HullArea.values()) {
            assertEquals(Optional.of(new TacticalAimButtons.Press(77L, new AimSpec.Area(area))),
                    TacticalAimButtons.press(TacticalAimButtons.area(area), Optional.of(HELD)));
        }
        assertEquals(Optional.of(new TacticalAimButtons.Press(77L, AimSpec.centre())),
                TacticalAimButtons.press(TacticalAimButtons.CENTRE, Optional.of(HELD)));
        assertEquals(Optional.of(new TacticalAimButtons.Press(77L, AimSpec.scienceMark())),
                TacticalAimButtons.press(TacticalAimButtons.MARK, Optional.of(HELD)));
    }

    @Test
    @DisplayName("the part keys step through the parts the seat was told, and wrap")
    void partKeysStep() {
        assertEquals(new AimSpec.Subsystem(0), aimAfter(TacticalAimButtons.PART_NEXT, AimSpec.centre()));
        assertEquals(new AimSpec.Subsystem(5), aimAfter(TacticalAimButtons.PART_PREVIOUS, AimSpec.centre()));
        assertEquals(new AimSpec.Subsystem(5), aimAfter(TacticalAimButtons.PART_NEXT, new AimSpec.Subsystem(2)));
        assertEquals(new AimSpec.Subsystem(0), aimAfter(TacticalAimButtons.PART_NEXT, new AimSpec.Subsystem(5)));
        assertEquals(new AimSpec.Subsystem(5), aimAfter(TacticalAimButtons.PART_PREVIOUS, new AimSpec.Subsystem(0)));
        // An index the seat no longer holds steps from the start, never into one it was not told of.
        assertEquals(new AimSpec.Subsystem(5), aimAfter(TacticalAimButtons.PART_NEXT, new AimSpec.Subsystem(4)));
    }

    @Test
    @DisplayName("with nothing designated, or no part told, an aim key selects nothing")
    void nothingToAim() {
        assertEquals(Optional.empty(), TacticalAimButtons.press(TacticalAimButtons.CENTRE, Optional.empty()));
        BridgeStatusSource.AimState blind = new BridgeStatusSource.AimState(77L, AimSpec.centre(), List.of());
        assertEquals(Optional.empty(), TacticalAimButtons.press(TacticalAimButtons.PART_NEXT, Optional.of(blind)));
        assertEquals(Optional.empty(), TacticalAimButtons.press(40, Optional.of(HELD)));
    }

    @Test
    @DisplayName("Science's MARK key marks the next part it was told, and CLEAR clears it")
    void scienceMarks() {
        BridgeStatusSource.MarkState unmarked =
                new BridgeStatusSource.MarkState(12L, OptionalInt.empty(), List.of(1, 3));
        assertEquals(Optional.of(new TacticalAimButtons.Mark(12L, OptionalInt.of(1))),
                TacticalAimButtons.mark(TacticalAimButtons.SCIENCE_MARK_NEXT, Optional.of(unmarked)));
        BridgeStatusSource.MarkState marked =
                new BridgeStatusSource.MarkState(12L, OptionalInt.of(3), List.of(1, 3));
        assertEquals(Optional.of(new TacticalAimButtons.Mark(12L, OptionalInt.of(1))),
                TacticalAimButtons.mark(TacticalAimButtons.SCIENCE_MARK_NEXT, Optional.of(marked)));
        assertEquals(Optional.of(new TacticalAimButtons.Mark(12L, OptionalInt.empty())),
                TacticalAimButtons.mark(TacticalAimButtons.SCIENCE_MARK_CLEAR, Optional.of(marked)));
        assertEquals(Optional.empty(),
                TacticalAimButtons.mark(TacticalAimButtons.SCIENCE_MARK_NEXT, Optional.empty()));
    }

    private static AimSpec aimAfter(int key, AimSpec current) {
        return TacticalAimButtons.press(key, Optional.of(new BridgeStatusSource.AimState(77L, current, HELD.parts())))
                .orElseThrow().aim();
    }
}

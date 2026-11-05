package dev.voidcraft.model.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.transporter.LandingClearance.CellKind;
import dev.voidcraft.model.transporter.LandingClearance.Verdict;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The standing rule of {@link LandingClearance} (plan sections 7.3 and 7.4). */
class LandingClearanceTest {

    private static final BlockCell FEET = new BlockCell(4, 2, 6);

    private static Verdict check(CellKind below, CellKind body, CellKind head) {
        Map<BlockCell, CellKind> cells = new HashMap<>();
        cells.put(new BlockCell(4, 1, 6), below);
        cells.put(FEET, body);
        cells.put(new BlockCell(4, 3, 6), head);
        return LandingClearance.check(cell -> cells.getOrDefault(cell, CellKind.PASSABLE), FEET);
    }

    @Test
    @DisplayName("a full floor and two passable cells is clear (the Endeavour's pad standing cell)")
    void clear() {
        assertEquals(Verdict.CLEAR, check(CellKind.FULL_SOLID, CellKind.PASSABLE, CellKind.PASSABLE));
    }

    @Test
    @DisplayName("no floor, a partial floor, a blocked body or head, and any hazard are each refused by name")
    void refusals() {
        assertEquals(Verdict.NO_FLOOR, check(CellKind.PASSABLE, CellKind.PASSABLE, CellKind.PASSABLE));
        assertEquals(Verdict.NO_FLOOR, check(CellKind.PARTIAL_SOLID, CellKind.PASSABLE, CellKind.PASSABLE));
        assertEquals(Verdict.OBSTRUCTED, check(CellKind.FULL_SOLID, CellKind.FULL_SOLID, CellKind.PASSABLE));
        assertEquals(Verdict.OBSTRUCTED, check(CellKind.FULL_SOLID, CellKind.PASSABLE, CellKind.PARTIAL_SOLID));
        assertEquals(Verdict.HAZARD, check(CellKind.HAZARD, CellKind.PASSABLE, CellKind.PASSABLE));
        assertEquals(Verdict.HAZARD, check(CellKind.FULL_SOLID, CellKind.HAZARD, CellKind.PASSABLE));
        assertEquals(Verdict.HAZARD, check(CellKind.FULL_SOLID, CellKind.PASSABLE, CellKind.HAZARD));
    }
}

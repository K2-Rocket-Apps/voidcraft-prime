package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TacticalConductorsTest {
    @Test
    void spansShareTheirParentDistanceWithoutJumpingAcrossACut() {
        var start = new BlockCell(0, 0, 0);
        var branch = new BlockCell(2, 0, 0);
        var end = new BlockCell(2, 0, 1);
        var dark = new BlockCell(4, 0, 0);
        var tail = new BlockCell(5, 0, 0);
        var cells = Set.of(start, new BlockCell(1, 0, 0), branch, end, dark, tail);
        var runs = new ArrayList<TacticalConductors.Span>();
        TacticalConductors.collect(2, cells, Set.of(start), runs);
        assertEquals(3, runs.size());
        assertTrue(runs.contains(new TacticalConductors.Span(2, start, branch, 0)));
        assertTrue(runs.contains(new TacticalConductors.Span(2, branch, end, 2)));
        assertTrue(runs.contains(new TacticalConductors.Span(2, dark, tail, -1)));
    }
}

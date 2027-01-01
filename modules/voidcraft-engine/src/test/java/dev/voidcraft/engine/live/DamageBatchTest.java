package dev.voidcraft.engine.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.body.CellMask;
import dev.voidcraft.engine.contact.LossCause;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class DamageBatchTest {

    private static final BodyId A = new BodyId(1);
    private static final BodyId B = new BodyId(2);
    private static final BodyId C = new BodyId(3);
    private static final BlockCell LOW = new BlockCell(2, -1, 0);
    private static final BlockCell HIGH = new BlockCell(-1, 0, 0);
    private static final BlockTypeId PLATE = LabTables.block("voidcraft:hull_plating");

    private static StepResult step(long number, Change... changes) {
        return new StepResult(new RegionView(number, new TreeMap<>()), List.of(changes), List.of(), List.of());
    }

    private static Change.CellLost loss(long number, BodyId body, BlockCell cell) {
        return new Change.CellLost(number, body, cell, PLATE, LossCause.CRUSHED, Optional.empty(), Optional.empty());
    }

    private static Change.Split split(long number, BodyId parent, BodyId child) {
        return new Change.Split(number, parent, child, Optional.empty(), CellMask.of(List.of(LOW)), CellMask.EMPTY,
                WorldVector.ZERO, WorldVector.ZERO);
    }

    @Test
    void everyCellIsWrittenOnceInKindShipAndCellOrderAcrossSteps() {
        var a = loss(2, A, HIGH);
        var b = loss(1, B, LOW);
        var dent = new Change.CellDamaged(2, B, HIGH, 0.5, CellDepth.NONE);
        var ground = new Change.GroundLost(2, B, LOW, PLATE, LossCause.TORN, Optional.empty());
        var one = step(1, b, new Change.CellDamaged(1, B, HIGH, 0.25, CellDepth.NONE),
                new Change.GroundDamaged(1, A, LOW, 0.25, CellDepth.NONE));
        var two = step(2, dent, a, loss(2, A, LOW), ground);
        var tick = new TickResult(List.of(one, two), List.of());
        var writes = DamageBatch.from(tick).edits();
        assertEquals(List.of(dent, loss(2, A, LOW), a, b, ground),
                writes.stream().map(DamageBatch.Edit::change).toList());
        assertThrows(UnsupportedOperationException.class, writes::clear);
        assertEquals(3, one.changes().size());
    }

    @Test
    void aLossOnTheGrandchildReplacesTheOriginalDentBeforeEitherMove() {
        var one = step(1, new Change.CellDamaged(1, A, LOW, 0.5, CellDepth.NONE), split(1, A, B));
        var two = step(2, split(2, B, C));
        var three = step(3, loss(3, C, LOW));
        assertEquals(List.of(new DamageBatch.Edit(A, LOW, loss(3, C, LOW))),
                DamageBatch.from(new TickResult(List.of(one, two, three), List.of())).edits());
    }

    @Test
    void looseCellsReplaceTheirDentsAndCallerChangesStayWithTheCaller() {
        var loose = new Change.Debris(2, B, Optional.empty(), CellMask.of(List.of(HIGH, LOW)),
                WorldVector.ZERO, WorldVector.ZERO);
        var one = step(1, new Change.CellDamaged(1, B, LOW, 0.5, CellDepth.NONE), loss(1, A, HIGH));
        var two = step(2, new Change.CellPlaced(2, A, HIGH, PLATE),
                new Change.CellLost(2, A, LOW, PLATE, LossCause.TAKEN, Optional.empty(), Optional.empty()), loose);
        assertEquals(List.of(new DamageBatch.Edit(B, LOW, loose), new DamageBatch.Edit(B, HIGH, loose)),
                DamageBatch.from(new TickResult(List.of(one, two), List.of())).edits());
    }

    @Test
    void aRawSliceCannotScheduleAnyWrites() {
        var raw = new StepResult(step(1).view(), List.of(loss(1, A, LOW)), List.of(), List.of(), Set.of(A));
        assertThrows(IllegalArgumentException.class,
                () -> DamageBatch.from(new TickResult(List.of(raw), List.of())));
    }
}

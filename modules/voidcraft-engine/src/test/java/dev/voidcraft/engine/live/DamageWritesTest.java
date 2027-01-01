package dev.voidcraft.engine.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.contact.LossCause;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.live.DamageBatch.Edit;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class DamageWritesTest {

    private static final BodyId A = new BodyId(1);
    private static final BodyId B = new BodyId(2);
    private static final BlockCell HERE = new BlockCell(1, 2, 3);
    private static final BlockCell THERE = new BlockCell(3, 2, 1);
    private final List<Edit> applied = new ArrayList<>();
    private final List<Edit> checked = new ArrayList<>();
    private final List<Long> seals = new ArrayList<>();

    private final DamageWrites.Blocks blocks = new DamageWrites.Blocks() {
        @Override
        public boolean unchanged(long seal, Edit edit) {
            seals.add(seal);
            return !edit.ground() || !edit.cell().equals(THERE);
        }

        @Override
        public boolean allowed(Edit edit) {
            checked.add(edit);
            return !edit.body().equals(B);
        }

        @Override
        public void write(Edit edit) {
            applied.add(edit);
        }
    };

    private static TickResult tick(Change... changes) {
        return new TickResult(List.of(new StepResult(new RegionView(3, new TreeMap<>()), List.of(changes),
                List.of(), List.of())), List.of());
    }

    private static Change.CellLost loss(BodyId id, BlockCell cell) {
        return new Change.CellLost(3, id, cell, LabTables.block("voidcraft:hull_plating"),
                LossCause.CRUSHED, Optional.empty(), Optional.empty());
    }

    @Test
    void aReplacementIsUntouchedAndADeniedLossIsReturnedForReconciliation() {
        var writes = new DamageWrites(4);
        var denied = new Edit(B, HERE, loss(B, HERE));
        var changed = new Edit(A, THERE, new Change.GroundDamaged(3, A, THERE, 0.25, CellDepth.NONE));
        var kept = new Edit(A, HERE, loss(A, HERE));
        writes.enqueue(4, tick(changed.change(), denied.change(), kept.change()));
        var result = writes.apply(blocks);
        assertEquals(List.of(kept, denied), checked);
        assertEquals(List.of(kept), applied);
        assertEquals(List.of(denied), result.refused());
        assertEquals(List.of(changed), result.stale());
        assertEquals(1, result.written());
        assertEquals(0, result.waiting());
        assertEquals(0, writes.apply(blocks).written());
    }

    @Test
    void oneWritePerTickGivesBothShipsATurnAndPreservesTheSeal() {
        var writes = new DamageWrites(1);
        writes.enqueue(9, tick(loss(A, HERE), loss(A, THERE), loss(B, THERE)));
        assertEquals(2, writes.apply(blocks).waiting());
        writes.enqueue(10, tick(new Change.GroundDamaged(3, A, HERE, 0.5, CellDepth.NONE)));
        assertEquals(1, writes.apply(blocks).refused().size());
        assertEquals(1, writes.apply(blocks).waiting());
        assertEquals(0, writes.apply(blocks).waiting());
        assertEquals(List.of(9L, 9L, 9L, 10L), seals);
        assertEquals(List.of(A, B, A, A), checked.stream().map(Edit::body).toList());
    }

    @Test
    void aPendingDentSupersededByALossNeverWritesTheOldState() {
        var writes = new DamageWrites(1);
        writes.enqueue(2, tick(new Change.CellDamaged(3, A, HERE, 0.5, CellDepth.NONE)));
        writes.enqueue(3, tick(loss(A, HERE)));
        assertEquals(0, writes.apply(blocks).waiting());
        assertEquals(List.of(new Edit(A, HERE, loss(A, HERE))), applied);
        assertEquals(List.of(3L), seals);
    }

    @Test
    void aTickCannotBeEnqueuedTwiceEvenAfterItsDamageWasApplied() {
        var writes = new DamageWrites(1);
        var tick = tick(loss(A, HERE));
        writes.enqueue(9, tick);
        writes.apply(blocks);
        assertThrows(IllegalArgumentException.class, () -> writes.enqueue(9, tick));
        assertThrows(IllegalArgumentException.class, () -> writes.enqueue(8, tick));
    }

    @Test
    void twoDentsThatKeepChangingBothGetATurn() {
        var writes = new DamageWrites(1);
        for (int i = 1; i <= 2; i++) {
            writes.enqueue(i, tick(new Change.CellDamaged(3, A, HERE, i * 0.1, CellDepth.NONE),
                    new Change.CellDamaged(3, A, THERE, i * 0.1, CellDepth.NONE)));
            assertEquals(1, writes.apply(blocks).waiting());
        }
        assertEquals(List.of(THERE, HERE), applied.stream().map(Edit::cell).toList());
        assertEquals(List.of(1L, 2L), seals);
        assertEquals(new Change.CellDamaged(3, A, HERE, 0.2, CellDepth.NONE), applied.get(1).change());
    }

    @Test
    void aCallerReplacingAWaitingCellCancelsEvenTheOlderBatch() {
        var writes = new DamageWrites(1);
        writes.enqueue(9, tick(loss(A, HERE), loss(A, THERE)));
        var placed = new Change.CellPlaced(3, A, HERE, loss(A, HERE).block());
        var taken = new Change.CellLost(3, A, THERE, placed.block(), LossCause.TAKEN,
                Optional.empty(), Optional.empty());
        writes.enqueue(10, tick(placed, taken));
        assertEquals(0, writes.apply(blocks).written());
        assertEquals(List.of(), seals);
        writes.enqueue(11, tick(placed, loss(A, HERE)));
        assertEquals(1, writes.apply(blocks).written());
        assertEquals(List.of(11L), seals);
    }

    @Test
    void restartingKeepsPendingEditsOriginalSealsAndTheNextGroupsTurn() {
        var writes = new DamageWrites(1);
        writes.enqueue(9, tick(loss(A, HERE), loss(A, THERE), loss(B, HERE)));
        assertEquals(2, writes.apply(blocks).waiting());
        var resumed = writes.snapshot().restore();
        assertThrows(IllegalArgumentException.class, () -> resumed.enqueue(9, tick()));
        assertEquals(1, resumed.apply(blocks).refused().size());
        assertEquals(1, resumed.apply(blocks).written());
        assertEquals(0, resumed.apply(blocks).written());
        assertEquals(List.of(A, B, A), checked.stream().map(Edit::body).toList());
        assertEquals(List.of(9L, 9L, 9L), seals);
    }
}

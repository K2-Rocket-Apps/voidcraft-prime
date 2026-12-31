package dev.voidcraft.client.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.farhull.FarHullBlocksWire;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.farhull.HullBlockShell;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** ADR-0182 Amendment 2: the client's store of a break-in's other ship, block for block. */
class FarHullBlockStoreTest {

    static final BlockSection.Entry PLATE = new BlockSection.Entry(new BlockTypeId("voidcraft", "hull_plate"), true,
            Optional.empty());
    static final BlockSection.Entry GLASS = new BlockSection.Entry(new BlockTypeId("minecraft", "glass"), true,
            Optional.empty());

    /** Sections in a row along x, a block at each section's corner and one of glass at (16s + 3, 2, 5). */
    static HullBlockShell shell(int count) {
        List<HullBlockShell.Section> sections = new ArrayList<>();
        for (int s = 0; s < count; s++) {
            short[] cells = new short[BlockSection.CELLS];
            cells[BlockSection.index(0, 0, 0)] = 1;
            cells[BlockSection.index(3, 2, 5)] = 2;
            sections.add(new HullBlockShell.Section(new BlockCell(16 * s, 0, 0), cells, 2));
        }
        return new HullBlockShell(BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(16 * count - 1, 15, 15)),
                List.of(PLATE, GLASS), sections, 2 * count);
    }

    /** Pieces of a shell big enough to need several: 33 sections, one batch is 32. */
    static List<FarHullBlocksWire.Piece> pieces(long id, int incarnation, int revision, int count) {
        List<FarHullBlocksWire.Piece> pieces = new ArrayList<>();
        for (byte[] message : FarHullBlocksWire.messages(id, incarnation, revision,
                FarHullBlocksWire.bodies(shell(count)))) {
            pieces.add(FarHullBlocksWire.decodePiece(message));
        }
        return pieces;
    }

    @Test
    void sheFillsInPieceByPieceAndIsCompleteWhenEveryPieceHasCome() {
        FarHullBlockStore store = new FarHullBlockStore();
        List<FarHullBlocksWire.Piece> pieces = pieces(9, 3, 1, 33);
        assertTrue(pieces.size() >= 3, "a header and at least two batches");
        assertFalse(store.accept(pieces.get(1)), "a batch before its header is not taken");
        assertTrue(store.accept(pieces.get(0)));
        FarHullBlockStore.Shown header = store.shown(9).orElseThrow();
        assertFalse(header.complete());
        assertEquals(new BlockCell(0, 0, 0), header.blocks().min());
        assertEquals(new BlockCell(16 * 33 - 1, 15, 15), header.blocks().max());
        assertEquals("minecraft:glass", header.blocks().palette().get(1).block());
        assertEquals(0, header.blocks().value(3, 2, 5), "nothing yet: air");
        long version = header.version();
        assertTrue(store.accept(pieces.get(1)));
        FarHullBlockStore.Shown some = store.shown(9).orElseThrow();
        assertTrue(some.version() > version, "the version moves on as she comes");
        assertEquals(2, some.blocks().value(3, 2, 5), "the glass of her first section");
        assertEquals(0, some.blocks().value(3, 3, 5), "air where nothing was sent");
        assertFalse(some.complete());
        for (FarHullBlocksWire.Piece piece : pieces.subList(2, pieces.size())) {
            assertTrue(store.accept(piece));
        }
        FarHullBlockStore.Shown whole = store.shown(9).orElseThrow();
        assertTrue(whole.complete());
        assertEquals(33, whole.blocks().sections().size());
        assertEquals(66, whole.blocks().blocks());
        assertEquals(1, whole.blocks().value(16 * 32, 0, 0), "her last section");
        assertFalse(store.accept(pieces.get(1)), "a piece twice is not taken");
    }

    @Test
    void aNewRevisionFillsInBesideTheCompleteOneWhichStaysShownUntilItIsWhole() {
        FarHullBlockStore store = new FarHullBlockStore();
        pieces(9, 3, 1, 2).forEach(store::accept);
        assertTrue(store.shown(9).orElseThrow().complete());
        List<FarHullBlocksWire.Piece> next = pieces(9, 3, 2, 2);
        assertTrue(store.accept(next.get(0)));
        assertEquals(1, store.shown(9).orElseThrow().blocks().revision(), "the whole one is still drawn");
        assertTrue(store.shown(9).orElseThrow().complete());
        next.subList(1, next.size()).forEach(store::accept);
        assertEquals(2, store.shown(9).orElseThrow().blocks().revision(), "and then the new one, whole");
        assertFalse(store.accept(pieces(9, 3, 1, 2).get(0)), "an older revision is not taken back");
    }

    @Test
    void anotherIncarnationReplacesHerAndShesLetGoWithTheBreakInsFarHull() {
        FarHullBlockStore store = new FarHullBlockStore();
        pieces(9, 3, 1, 2).forEach(store::accept);
        pieces(4, 1, 1, 2).forEach(store::accept);
        assertTrue(store.accept(pieces(9, 4, 1, 2).get(0)));
        assertEquals(4, store.shown(9).orElseThrow().blocks().incarnation());
        assertFalse(store.shown(9).orElseThrow().complete(), "nothing of the old incarnation is hers");
        store.retain(id -> id == 9 ? OptionalInt.of(4) : OptionalInt.empty());
        assertTrue(store.shown(9).isPresent());
        assertEquals(Optional.empty(), store.shown(4), "the far hulls let her go: so is her shell");
        store.retain(id -> OptionalInt.of(5));
        assertEquals(Optional.empty(), store.shown(9), "held there under another incarnation: dropped");
    }

    @Test
    void aShellThatDoesNotAddUpIsDroppedWholeAndAtMostSixteenAreHeld() {
        FarHullBlockStore store = new FarHullBlockStore();
        List<FarHullBlocksWire.Piece> pieces = pieces(9, 3, 1, 33);
        store.accept(pieces.get(0));
        FarHullBlocksWire.Piece bad = new FarHullBlocksWire.Piece(9, 3, 1, 1, pieces.size(), new byte[] {1, 2, 3});
        assertFalse(store.accept(bad));
        assertEquals(Optional.empty(), store.shown(9), "a malformed batch drops what was coming of her");
        assertTrue(store.describe().contains("malformed=1"), store.describe());
        for (int id = 100; id < 100 + FarHullBlockStore.MAX_HULLS; id++) {
            assertTrue(store.accept(pieces(id, 1, 1, 1).get(0)));
        }
        assertFalse(store.accept(pieces(999, 1, 1, 1).get(0)), "the seventeenth is not held");
    }

    /** A mesh made of a complete shell is current while that shell is shown, whatever comes beside it. */
    @Test
    void theVersionStaysWhileTheSameCompleteShellIsShown() {
        FarHullBlockStore store = new FarHullBlockStore();
        pieces(9, 3, 1, 33).forEach(store::accept);
        FarHullBlockStore.Shown whole = store.shown(9).orElseThrow();
        List<FarHullBlocksWire.Piece> newer = pieces(9, 3, 2, 33);
        assertTrue(store.accept(newer.get(0)));
        assertTrue(store.accept(newer.get(1)));
        FarHullBlockStore.Shown still = store.shown(9).orElseThrow();
        assertSame(whole.blocks(), still.blocks(), "the same complete shell is shown");
        assertEquals(whole.version(), still.version(), "a header and a batch of revision 2 beside her change nothing");
        FarHullBlocksWire.Piece bad = new FarHullBlocksWire.Piece(9, 3, 2, 2, newer.size(), new byte[] {1, 2, 3});
        assertFalse(store.accept(bad));
        assertSame(whole.blocks(), store.shown(9).orElseThrow().blocks(), "the broken newer one was dropped");
        assertEquals(whole.version(), store.shown(9).orElseThrow().version(), "and what is shown is still hers");
        List<FarHullBlocksWire.Piece> third = pieces(9, 3, 3, 33);
        third.subList(0, third.size() - 1).forEach(store::accept);
        assertEquals(whole.version(), store.shown(9).orElseThrow().version(), "all but the last piece of revision 3");
        assertTrue(store.accept(third.get(third.size() - 1)));
        FarHullBlockStore.Shown next = store.shown(9).orElseThrow();
        assertEquals(3, next.blocks().revision());
        assertNotEquals(whole.version(), next.version(), "revision 3 whole takes her place: that is a change");
    }

    /** No two different shells, of one ship or of several, ever share a version while the client is in the world. */
    @Test
    void noOtherShellEverHasTheSameVersion() {
        FarHullBlockStore store = new FarHullBlockStore();
        Set<Long> seen = new HashSet<>();
        Set<Object> shells = new HashSet<>();
        Runnable look = () -> {
            for (long id : List.copyOf(store.ids())) {
                FarHullBlockStore.Shown shown = store.shown(id).orElseThrow();
                // A version is new exactly when what is shown is: the shell, or more of it.
                Object what = List.of(shown.blocks(), shown.blocks().sections().size()); // Blocks: by identity
                assertEquals(shells.add(what), seen.add(shown.version()), "ship " + id + " " + what);
            }
        };
        for (int incarnation = 3; incarnation <= 5; incarnation++) {
            for (FarHullBlocksWire.Piece piece : pieces(9, incarnation, 1, 33)) {
                store.accept(piece);
                look.run();
            }
            for (FarHullBlocksWire.Piece piece : pieces(4, incarnation, 1, 33)) {
                store.accept(piece);
                look.run();
            }
        }
        long last = store.shown(9).orElseThrow().version();
        store.retain(id -> OptionalInt.empty());
        pieces(9, 5, 1, 33).forEach(store::accept);
        long again = store.shown(9).orElseThrow().version();
        assertFalse(seen.contains(again), "let go and sent again: a new shell, " + last + " then " + again);
        store.clear();
        pieces(9, 5, 1, 33).forEach(store::accept);
        long back = store.shown(9).orElseThrow().version();
        assertFalse(seen.contains(back) || back == again, "nor after the client left the world and came back");
    }
}

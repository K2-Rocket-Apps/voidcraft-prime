package dev.voidcraft.client.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.farhull.FarHullWire;
import dev.voidcraft.model.farhull.FarHullEntry;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Issue #999's client store: what it holds of each far hull and what it asks the server for.
 *
 * <p>Red without {@link FarHullStore}: nothing on the client keeps a far hull's shape, so nothing could draw one. Red
 * without the revision fence a piece of an old shape would be stitched into a new one; red without keeping the old
 * revision's levels an edited hull would vanish until her new shape arrived; red without the retry interval the client
 * would ask for the same level twenty times a second.
 */
class FarHullStoreTest {

    private static FarHullEntry.Update update(long id, int incarnation, int revision) {
        return new FarHullEntry.Update(id, incarnation, revision, new WorldPoint(5_000, 64, 0), new ModelPoint(0, 0, 0),
                Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO, 300f, 0);
    }

    private static FarHullWire.Motion motion(FarHullEntry... entries) {
        return new FarHullWire.Motion(1, List.of(entries));
    }

    /** A level of 120 x 120 one-cell quads: about 100 KB, so several pieces. */
    private static FarHullLevel big(int number) {
        int[] quads = new int[2 * 120 * 120];
        int i = 0;
        for (int u = 0; u < 120; u++) {
            for (int v = 0; v < 120; v++) {
                quads[i++] = FarHullLevel.packA(2, 0, u, v);
                quads[i++] = FarHullLevel.packB(1, 1, 0);
            }
        }
        return new FarHullLevel(number, new ModelPoint(0, 0, 0), 5f * (1 << number), 120, 120, 120,
                new int[] {0x808080}, quads);
    }

    private static FarHullLevel small(int number) {
        return new FarHullLevel(number, new ModelPoint(0, 0, 0), 5f * (1 << number), 2, 2, 2, new int[] {0x808080},
                new int[] {FarHullLevel.packA(0, 0, 0, 0), FarHullLevel.packB(2, 2, 0)});
    }

    private static List<FarHullWire.Piece> pieces(long id, int incarnation, int revision, FarHullLevel level) {
        List<FarHullWire.Piece> pieces = new ArrayList<>();
        for (byte[] piece : FarHullWire.encodePieces(id, incarnation, revision, level.level(),
                FarHullWire.encodeLevel(level))) {
            pieces.add(FarHullWire.decodePiece(piece));
        }
        return pieces;
    }

    @Test
    void theCoarsestLevelIsAskedForFirstAndNotAgainTooSoon() {
        FarHullStore store = new FarHullStore();
        store.accept(motion(update(9, 1, 1)), 0.0);
        List<FarHullWire.Request> asked = store.requests(0.0, hull -> 0);
        assertEquals(List.of(new FarHullWire.Request(9, 1, 1, 2), new FarHullWire.Request(9, 1, 1, 0)), asked);
        assertTrue(store.requests(1.0, hull -> 0).isEmpty(), "not again within the retry interval");
        assertEquals(2, store.requests(FarHullStore.REQUEST_RETRY_SECONDS + 0.1, hull -> 0).size(),
                "asked again once it has had time to arrive and has not");
    }

    @Test
    void aLevelArrivesInPiecesInAnyOrder() {
        FarHullStore store = new FarHullStore();
        store.accept(motion(update(9, 1, 1)), 0.0);
        FarHullLevel level = big(0);
        List<FarHullWire.Piece> pieces = pieces(9, 1, 1, level);
        assertTrue(pieces.size() > 2, "the level is several pieces: " + pieces.size());
        Collections.reverse(pieces);
        Optional<FarHullStore.Hull> done = Optional.empty();
        for (FarHullWire.Piece piece : pieces) {
            assertTrue(done.isEmpty(), "complete only at the last piece");
            done = store.accept(piece);
        }
        assertTrue(done.isPresent());
        assertEquals(level, done.orElseThrow().held(0));
        assertTrue(done.orElseThrow().ready(0.0));
        assertEquals(List.of(new FarHullWire.Request(9, 1, 1, 2)), store.requests(0.0, hull -> 0),
                "the level received is not asked for again");
    }

    @Test
    void aOnePieceLevelIsCompleteAtOnce() {
        FarHullStore store = new FarHullStore();
        store.accept(motion(update(9, 1, 1)), 0.0);
        List<FarHullWire.Piece> pieces = pieces(9, 1, 1, small(2));
        assertEquals(1, pieces.size());
        assertTrue(store.accept(pieces.get(0)).isPresent());
        assertEquals(small(2), store.hull(9).orElseThrow().held(2));
    }

    @Test
    void piecesOfAnotherRevisionOrIncarnationAreDropped() {
        FarHullStore store = new FarHullStore();
        store.accept(motion(update(9, 1, 2)), 0.0);
        assertTrue(store.accept(pieces(9, 1, 1, small(2)).get(0)).isEmpty(), "an old revision's piece");
        assertTrue(store.accept(pieces(9, 2, 2, small(2)).get(0)).isEmpty(), "another incarnation's piece");
        assertTrue(store.accept(pieces(8, 1, 2, small(2)).get(0)).isEmpty(), "a hull it was never told of");
        assertNull(store.hull(9).orElseThrow().held(2));
    }

    @Test
    void anEditedHullStaysDrawableUntilHerNewShapeArrives() {
        FarHullStore store = new FarHullStore();
        store.accept(motion(update(9, 1, 1)), 0.0);
        store.accept(pieces(9, 1, 1, small(2)).get(0));
        FarHullLevel old = store.hull(9).orElseThrow().held(2);
        store.accept(motion(update(9, 1, 2)), 1.0);
        FarHullStore.Hull hull = store.hull(9).orElseThrow();
        assertNull(hull.held(2), "the old revision is not the current one");
        assertSame(old, hull.drawable(2), "but is drawn until the new one arrives");
        assertTrue(hull.ready(1.0));
        assertEquals(new FarHullWire.Request(9, 1, 2, 2), store.requests(1.0, h -> 2).get(0),
                "the new revision is asked for");
        FarHullLevel edited = new FarHullLevel(2, new ModelPoint(0, 0, 0), 20f, 2, 2, 2, new int[] {0xff0000},
                new int[] {FarHullLevel.packA(1, 2, 0, 0), FarHullLevel.packB(2, 2, 0)});
        store.accept(pieces(9, 1, 2, edited).get(0));
        assertEquals(edited, hull.drawable(2));
    }

    @Test
    void aNewIncarnationForgetsTheOldShape() {
        FarHullStore store = new FarHullStore();
        store.accept(motion(update(9, 1, 1)), 0.0);
        store.accept(pieces(9, 1, 1, small(2)).get(0));
        store.accept(motion(update(9, 2, 1)), 1.0);
        assertNull(store.hull(9).orElseThrow().drawable(2), "a rebuilt ship is not drawn with her old hull");
    }

    @Test
    void goneAndSilentHullsAreForgotten() {
        FarHullStore store = new FarHullStore();
        store.accept(motion(update(9, 1, 1), update(10, 1, 1)), 0.0);
        assertEquals(List.of(9L), store.accept(motion(new FarHullEntry.Gone(9, 1, 1, FarHullEntry.Reason.RETIRED)),
                1.0));
        assertTrue(store.hull(9).isEmpty());
        assertTrue(store.expire(FarHullStore.FORGET_SECONDS - 1).isEmpty());
        assertEquals(List.of(10L), store.expire(FarHullStore.FORGET_SECONDS + 1));
    }

    @Test
    void theStoreIsBounded() {
        FarHullStore store = new FarHullStore();
        for (int id = 0; id < FarHullStore.MAX_HULLS + 10; id++) {
            store.accept(motion(update(id, 1, 1)), 0.0);
        }
        assertEquals(FarHullStore.MAX_HULLS, store.hulls().size());
        assertTrue(store.requests(0.0, hull -> 0).size() <= FarHullWire.MAX_REQUESTS);
        assertNotNull(store.describe());
    }
}

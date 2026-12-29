package dev.voidcraft.client.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * What the store keeps for a far hull's warp: when she appeared by a jump, and her shape while she is away.
 *
 * <p>Red without {@link FarHullStore.Hull#arrivedAt}: nothing on the client could tell a hull that jumped into view
 * from one that flew into it, so a warp arrival stood at rest before it was played. Red without
 * {@link FarHullStore#keepShape}: a ship seen to warp away came back as a stranger, her shape asked for again and her
 * arrival played before it came, so she stood there finished.
 */
class FarHullStoreWarpTest {

    private static final long SHIP = 7;

    private static FarHullEntry.Update update(int revision, int flags) {
        return new FarHullEntry.Update(SHIP, 3, revision, new WorldPoint(9_000, 64, 0), new ModelPoint(0, 0, 0),
                Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO, 40f, flags);
    }

    private static FarHullWire.Motion motion(FarHullEntry... entries) {
        return new FarHullWire.Motion(1, List.of(entries));
    }

    private static FarHullLevel level(int number) {
        return new FarHullLevel(number, new ModelPoint(0, 0, 0), 4f * (1 << number), 2, 2, 2, new int[] {0x808080},
                new int[] {FarHullLevel.packA(0, 0, 0, 0), FarHullLevel.packB(2, 2, 0)});
    }

    private static void deliver(FarHullStore store, int revision, FarHullLevel level) {
        for (byte[] piece : FarHullWire.encodePieces(SHIP, 3, revision, level.level(),
                FarHullWire.encodeLevel(level))) {
            store.accept(FarHullWire.decodePiece(piece));
        }
    }

    private static FarHullEntry.Gone gone() {
        return new FarHullEntry.Gone(SHIP, 3, 1, FarHullEntry.Reason.HIDDEN);
    }

    @Test
    void aHullThatJumpedIntoViewSaysWhenAndKeepsSayingIt() {
        FarHullStore store = new FarHullStore();
        store.accept(motion(update(1, 0)), 5.0);
        assertTrue(Double.isNaN(store.hull(SHIP).orElseThrow().arrivedAt()), "one who flew into view did not arrive");
        store.accept(motion(update(1, FarHullEntry.DISCONTINUOUS | FarHullEntry.ARRIVED)), 10.0);
        store.accept(motion(update(1, 0)), 11.5);
        assertEquals(10.0, store.hull(SHIP).orElseThrow().arrivedAt(), 1e-12,
                "the moment she arrived, not the latest update");
        assertEquals(11.5, store.hull(SHIP).orElseThrow().motion().receivedAt(), 1e-12);
    }

    @Test
    void aShapeKeptAsSheLeavesIsHersAtOnceWhenSheComesBack() {
        FarHullStore store = new FarHullStore();
        store.accept(motion(update(1, 0)), 0.0);
        deliver(store, 1, level(2));
        FarHullLevel coarse = store.hull(SHIP).orElseThrow().held(2);
        store.keepShape(SHIP, 0.0);
        store.accept(motion(gone()), 1.0);
        assertTrue(store.hull(SHIP).isEmpty());
        store.accept(motion(update(1, FarHullEntry.DISCONTINUOUS | FarHullEntry.ARRIVED)), 90.0);
        FarHullStore.Hull back = store.hull(SHIP).orElseThrow();
        assertSame(coarse, back.held(2), "her shape is the very one she left with, so its mesh is too");
        assertTrue(back.ready(90.0), "drawable with her first update");
        assertTrue(store.requests(90.0, hull -> 2).isEmpty(), "and not asked for again");
    }

    @Test
    void aKeptShapeIsNotHersAfterSheChanged() {
        FarHullStore store = new FarHullStore();
        store.accept(motion(update(1, 0)), 0.0);
        deliver(store, 1, level(2));
        store.keepShape(SHIP, 0.0);
        store.accept(motion(gone()), 1.0);
        store.accept(motion(update(2, FarHullEntry.ARRIVED)), 30.0);
        assertNull(store.hull(SHIP).orElseThrow().drawable(2), "a new revision is a new shape");
    }

    @Test
    void aForgottenShapeIsGoneAndOnlyAFewAreKept() {
        FarHullStore store = new FarHullStore();
        store.accept(motion(update(1, 0)), 0.0);
        deliver(store, 1, level(2));
        store.keepShape(SHIP, 0.0);
        store.forgetShape(SHIP);
        store.accept(motion(gone()), 1.0);
        store.accept(motion(update(1, 0)), 2.0);
        assertNull(store.hull(SHIP).orElseThrow().drawable(2), "her stealth hid her: nothing of her is kept");

        FarHullStore many = new FarHullStore();
        for (long id = 100; id < 100 + FarHullStore.KEPT_SHAPES + 1; id++) {
            many.accept(motion(new FarHullEntry.Update(id, 1, 1, new WorldPoint(9_000, 64, 0),
                    new ModelPoint(0, 0, 0), Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO, 40f, 0)), id);
            for (byte[] piece : FarHullWire.encodePieces(id, 1, 1, 2, FarHullWire.encodeLevel(level(2)))) {
                many.accept(FarHullWire.decodePiece(piece));
            }
            many.keepShape(id, id);
            many.accept(motion(new FarHullEntry.Gone(id, 1, 1, FarHullEntry.Reason.HIDDEN)), id);
        }
        many.accept(motion(new FarHullEntry.Update(100, 1, 1, new WorldPoint(9_000, 64, 0), new ModelPoint(0, 0, 0),
                Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO, 40f, 0)), 500);
        assertNull(many.hull(100).orElseThrow().drawable(2), "the oldest kept shape made room for the newest");
        long newest = 100 + FarHullStore.KEPT_SHAPES;
        many.accept(motion(new FarHullEntry.Update(newest, 1, 1, new WorldPoint(9_000, 64, 0),
                new ModelPoint(0, 0, 0), Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO, 40f, 0)), 500);
        assertTrue(many.hull(newest).orElseThrow().drawable(2) != null, "the newest is kept");
    }
}

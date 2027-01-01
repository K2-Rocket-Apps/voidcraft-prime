package dev.voidcraft.adapter.fabric.client.farhull;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.client.farhull.FarHullOwnership;
import dev.voidcraft.client.farhull.FarHullPose;
import dev.voidcraft.client.farhull.FarHullStore;
import dev.voidcraft.contract.farhull.FarHullWire;
import dev.voidcraft.contract.warp.WarpRenderMotion;
import dev.voidcraft.model.farhull.FarHullEntry;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * A far hull's warp (Issue #999 with ADR-0171): a ship 2 to 16 km off is told of by her warp events, but this client
 * holds only her far hull, which until now stood still and was simply gone when the stream dropped her, and was simply
 * there when she came. {@link FarHullWarps} finds her where an event says, moves her with the same motion the engine's
 * ships are moved with, holds her through her jump, keeps her from standing at rest before her arrival plays, hands
 * her to and from the engine, and lets her go when her stealth hides her.
 */
class FarHullWarpsTest {

    private static final long A = 11;
    private static final long B = 12;
    private static final double SECOND = 1e9;

    @Test
    void warpMovesThePivotAndRollsTheScaledAxesBeforeTurningToWorld() {
        // A quarter turn about Y maps port (+X) to -Z and bow (+Z) to +X.
        // The roll maps port to up and up to starboard. It does not rotate the pivot offset.
        Vector3d pivot = new Vector3d(7, 11, 13);
        Matrix4d world = ClientShips.engine().warpToWorld(new Vector3d(100, 200, 300), pivot,
                new Quaterniond().rotationY(Math.PI / 2), new Vector3d(2, 3, 4),
                new double[] {2, 3, 4, 5, 1, Math.PI / 2}, new Matrix4d());
        assertTrue(world.transformPosition(new Vector3d(pivot)).equals(new Vector3d(116, 209, 296), 1e-9));
        assertTrue(world.transformDirection(new Vector3d(1, 0, 0)).equals(new Vector3d(0, 2, 0), 1e-9));
        assertTrue(world.transformDirection(new Vector3d(0, 1, 0)).equals(new Vector3d(0, 0, 3), 1e-9));
        assertTrue(world.transformDirection(new Vector3d(0, 0, 1)).equals(new Vector3d(20, 0, 0), 1e-9));
    }

    /** A stand-in for Valkyrien Skies and the stealth rule. */
    private static final class Engine implements FarHullWarps.Engine {
        final Map<Long, Double> loaded = new HashMap<>();
        final Map<Long, WarpRenderMotion> moving = new HashMap<>();
        final Set<Long> hidden = new HashSet<>();
        boolean passDraws = true;

        @Override
        public boolean loaded(long id) {
            return loaded.containsKey(id);
        }

        @Override
        public double coverage(long id) {
            return loaded.getOrDefault(id, 0.0);
        }

        @Override
        public boolean moving(long id) {
            return moving.containsKey(id);
        }

        @Override
        public boolean start(long id, WarpRenderMotion motion) {
            if (!loaded(id)) {
                return false;
            }
            moving.put(id, motion);
            return true;
        }

        @Override
        public boolean hides(long id) {
            return hidden.contains(id);
        }

        @Override
        public boolean farPassDraws() {
            return passDraws;
        }
    }

    /** A motion of fixed offsets, ended by hand. */
    private static final class Fixed implements WarpRenderMotion {
        double[] offsets;
        final boolean holds;

        Fixed(boolean holds, double... offsets) {
            this.holds = holds;
            this.offsets = offsets;
        }

        @Override
        public double[] at(long nanos) {
            return offsets == null ? null : offsets.clone();
        }

        @Override
        public boolean holdsThroughJump() {
            return holds;
        }
    }

    private static final Quaterniond TURNED = new Quaterniond().rotateY(0.6).rotateX(0.1);

    private static Rotation rotation(Quaterniond q) {
        return Rotation.normalized(q.x, q.y, q.z, q.w);
    }

    private static final ModelPoint ANCHOR = new ModelPoint(100.5, 64.5, 200.5);

    private static FarHullEntry.Update update(long id, WorldPoint at, ModelPoint anchor, int flags) {
        return new FarHullEntry.Update(id, 1, 1, at, anchor, rotation(TURNED), WorldVector.ZERO, WorldVector.ZERO,
                30f, flags);
    }

    /** Level 0 of a 20 x 10 x 40 block hull whose corner is ship-local (90, 60, 180), one block a cell. */
    private static FarHullLevel level() {
        return new FarHullLevel(0, new ModelPoint(90, 60, 180), 1f, 20, 10, 40, new int[] {0x808080},
                new int[] {FarHullLevel.packA(0, 0, 0, 0), FarHullLevel.packB(10, 40, 0)});
    }

    private static void arrive(FarHullStore store, long id, WorldPoint at, double now, int flags) {
        arrive(store, id, at, ANCHOR, now, flags);
    }

    private static void arrive(FarHullStore store, long id, WorldPoint at, ModelPoint anchor, double now, int flags) {
        store.accept(new FarHullWire.Motion(1, List.of(update(id, at, anchor, flags))), now);
        if (store.hull(id).orElseThrow().drawable(0) == null) {
            for (byte[] piece : FarHullWire.encodePieces(id, 1, 1, 0, FarHullWire.encodeLevel(level()))) {
                store.accept(FarHullWire.decodePiece(piece));
            }
        }
    }

    private static void gone(FarHullStore store, long id, double now) {
        store.accept(new FarHullWire.Motion(1, List.of(new FarHullEntry.Gone(id, 1, 1,
                FarHullEntry.Reason.HIDDEN))), now);
    }

    private static long at(double seconds) {
        return (long) (seconds * SECOND);
    }

    private static final WorldPoint HERE = new WorldPoint(41_000, 80, -3_000);

    private static boolean drawsAt(FarHullWarps warps, long id, WorldPoint where, long nanos, long frame) {
        for (FarHullWarps.Moving m : warps.frame(nanos, frame)) {
            if (m.id() == id) {
                return m.pose().worldAnchor().distanceTo(where) < 1e-6;
            }
        }
        return false;
    }

    private static boolean draws(FarHullWarps warps, long id, long nanos, long frame) {
        for (FarHullWarps.Moving m : warps.frame(nanos, frame)) {
            if (m.id() == id) {
                return true;
            }
        }
        return false;
    }

    @Nested
    class Finding {
        @Test
        void theHullWhoseExtentHoldsThePointIsHers() {
            FarHullStore store = new FarHullStore();
            Engine engine = new Engine();
            FarHullWarps warps = new FarHullWarps(store, engine);
            arrive(store, A, HERE, 0, 0);
            // B's anchor is at her bow, 60 m along A's: B spans 21 to 61 m along A's bow, A -20.5 to 19.5 m.
            Vector3d bow = TURNED.transform(new Vector3d(0, 0, 1));
            arrive(store, B, new WorldPoint(HERE.x() + bow.x * 60, HERE.y() + bow.y * 60, HERE.z() + bow.z * 60),
                    new ModelPoint(100.5, 64.5, 219), 0, 0);
            assertEquals(A, warps.find(HERE.x(), HERE.y(), HERE.z(), false, at(1)).orElseThrow().id(),
                    "the event at her own anchor is hers");
            Vector3d inA = new Vector3d(bow).mul(14).add(HERE.x(), HERE.y(), HERE.z());
            assertEquals(A, warps.find(inA.x, inA.y, inA.z, false, at(1)).orElseThrow().id());
            Vector3d inB = new Vector3d(bow).mul(22).add(HERE.x(), HERE.y(), HERE.z());
            assertEquals(B, warps.find(inB.x, inB.y, inB.z, false, at(1)).orElseThrow().id(),
                    "held by B's extent, though 22 m from A's anchor, within her reach, and 38 m from B's");
            Vector3d outside = new Vector3d(TURNED.transform(new Vector3d(1, 0, 0))).mul(25)
                    .add(HERE.x(), HERE.y(), HERE.z());
            // Every event is told at the ship's own anchor, which lies in her own extent: a point outside every
            // extent is a ship whose far hull this client does not hold (a shuttle too small to be sent at this
            // range), never her neighbour, though it is within the neighbour's radius.
            assertTrue(warps.find(outside.x, outside.y, outside.z, false, at(1)).isEmpty(),
                    "outside both: nobody, not the nearest");
            assertTrue(warps.find(outside.x, outside.y, outside.z, true, at(1)).isEmpty(), "nor for an arrival");
            assertTrue(warps.find(HERE.x() + 500, HERE.y(), HERE.z(), false, at(1)).isEmpty(), "nobody out of reach");
        }

        @Test
        void aShipHerStealthHidesIsNeverFound() {
            FarHullStore store = new FarHullStore();
            Engine engine = new Engine();
            FarHullWarps warps = new FarHullWarps(store, engine);
            arrive(store, A, HERE, 0, 0);
            engine.hidden.add(A);
            assertTrue(warps.find(HERE.x(), HERE.y(), HERE.z(), false, at(1)).isEmpty());
            assertTrue(warps.hull(A, at(1)).isEmpty());
        }

        @Test
        void sheGivesTheWarpTheHullTheEngineWouldWereSheLoaded() {
            FarHullStore store = new FarHullStore();
            FarHullWarps warps = new FarHullWarps(store, new Engine());
            arrive(store, A, HERE, 0, 0);
            FarHullWarp.Hull far = warps.find(HERE.x(), HERE.y(), HERE.z(), false, at(1)).orElseThrow();
            // The engine's ship-to-world of the same ship: T(position) R S T(-position in ship), scale 1, and her
            // block extent (90, 60, 180) to (109, 69, 219) inclusive, as WarpHull.of reads them.
            Matrix4d engineToWorld = new Matrix4d().translation(HERE.x(), HERE.y(), HERE.z()).rotate(TURNED)
                    .translate(-100.5, -64.5, -200.5);
            FarHullWarp.Hull near = FarHullWarp.Hull.of(A, engineToWorld, 90, 60, 180, 20, 10, 40);
            assertArrayEquals(near.centre(), far.centre(), 1e-9);
            assertArrayEquals(near.right(), far.right(), 1e-12);
            assertArrayEquals(near.up(), far.up(), 1e-12);
            assertArrayEquals(near.bow(), far.bow(), 1e-12, "her model +z is her bow on both");
            assertArrayEquals(near.size(), far.size(), 1e-12);
            Vector3d bow = TURNED.transform(new Vector3d(0, 0, 1));
            assertArrayEquals(new double[] {bow.x, bow.y, bow.z}, far.bow(), 1e-12);
        }
    }

    @Nested
    class Moving {
        @Test
        void sheIsDrawnByTheSameMatrixTheEnginesShipsAre() {
            FarHullStore store = new FarHullStore();
            FarHullWarps warps = new FarHullWarps(store, new Engine());
            arrive(store, A, HERE, 0, 0);
            double[] o = {0.5, -1, 300, 50, 1, 0.2};
            assertTrue(warps.start(A, new Fixed(true, o), false, at(1)));
            FarHullWarps.Moving m = warps.frame(at(1), 1).get(0);
            Matrix4d far = FarHullWarps.toWorld(m.pose(), m.offsets(), new Matrix4d());
            Matrix4d engine = ClientShips.engine().warpToWorld(new Vector3d(HERE.x(), HERE.y(), HERE.z()),
                    new Vector3d(100.5, 64.5, 200.5), TURNED, new Vector3d(1, 1, 1), o, new Matrix4d());
            assertTrue(far.equals(engine, 1e-6), "far " + far + " engine " + engine);
            // At rest it is the far pass's own pose: her anchor at her world anchor, turned.
            FarHullPose pose = m.pose();
            Matrix4d rest = FarHullWarps.toWorld(pose, new double[] {0, 0, 0, 1, 1, 0}, new Matrix4d());
            Vector3d corner = rest.transformPosition(new Vector3d(90, 60, 180));
            Vector3d expected = TURNED.transform(new Vector3d(90 - 100.5, 60 - 64.5, 180 - 200.5))
                    .add(HERE.x(), HERE.y(), HERE.z());
            assertTrue(corner.distance(expected) < 1e-6);
        }

        @Test
        void aHeldHullOutlivesTheStreamDroppingHerHerJumpAndHerExpiry() {
            FarHullStore store = new FarHullStore();
            FarHullWarps warps = new FarHullWarps(store, new Engine());
            arrive(store, A, HERE, 0, 0);
            warps.start(A, new Fixed(true, 0, 0, 5, 2, 1, 0), false, at(1));
            assertTrue(drawsAt(warps, A, HERE, at(1), 1));
            // The stream drops her: the server put her in her corridor and holds her back from everyone.
            gone(store, A, 2);
            warps.tick(at(2));
            assertTrue(drawsAt(warps, A, HERE, at(2), 2), "held where she was after the stream dropped her");
            // Told of again at once at her destination, thousands of metres off: still drawn where she was.
            arrive(store, A, new WorldPoint(HERE.x() + 9_000, 80, HERE.z()), 3, FarHullEntry.DISCONTINUOUS);
            warps.tick(at(3));
            assertTrue(drawsAt(warps, A, HERE, at(3), 3), "held through her jump");
        }

        @Test
        void aHeldHullOutlivesHerExpiryFromTheStore() {
            FarHullStore store = new FarHullStore();
            FarHullWarps warps = new FarHullWarps(store, new Engine());
            arrive(store, A, HERE, 0, 0);
            warps.start(A, new Fixed(true, 0, 0, 0, 1, 1, 0), false, at(1));
            warps.frame(at(1), 1);
            // Her updates stopped (the server hid her and its word was lost): stale, then forgotten by the store.
            assertTrue(drawsAt(warps, A, HERE, at(8), 2), "stale, still held");
            store.expire(FarHullStore.FORGET_SECONDS + 1);
            assertTrue(store.hull(A).isEmpty());
            warps.tick(at(FarHullStore.FORGET_SECONDS + 1));
            assertTrue(drawsAt(warps, A, HERE, at(FarHullStore.FORGET_SECONDS + 1), 3), "expired, still held");
            warps.tick(at(FarHullStore.FORGET_SECONDS + 2 + FarHullWarps.HOLD_SECONDS));
            assertFalse(warps.moving(A), "never held for good");
        }

        @Test
        void whenHerMotionEndsSheIsLetGoAndDoesNotFlashBackAtEitherPlace() {
            FarHullStore store = new FarHullStore();
            FarHullWarps warps = new FarHullWarps(store, new Engine());
            arrive(store, A, HERE, 0, 0);
            Fixed going = new Fixed(true, 0, 0, 400, 50, 0, 0); // gone: hidden at the end of her departure
            warps.start(A, going, false, at(1));
            warps.frame(at(1), 1);
            going.offsets = null;
            assertTrue(warps.frame(at(1.1), 2).isEmpty(), "let go at once");
            assertFalse(warps.moving(A));
            FarHullStore.Hull stale = store.hull(A).orElseThrow();
            assertTrue(warps.skips(stale, at(1.2)), "the stream's last word of her where she was is not drawn");
            arrive(store, A, new WorldPoint(HERE.x() + 9_000, 80, HERE.z()), 5,
                    FarHullEntry.DISCONTINUOUS | FarHullEntry.ARRIVED);
            assertTrue(warps.skips(store.hull(A).orElseThrow(), at(5.1)),
                    "nor at her destination before her arrival is played");
            assertFalse(warps.skips(store.hull(A).orElseThrow(), at(5 + FarHullWarps.ARRIVED_SECONDS + 0.1)),
                    "but not for good if no word of it comes");
        }

        @Test
        void aSpinUpCalledOffLetsHerGoWhereSheStands() {
            FarHullStore store = new FarHullStore();
            FarHullWarps warps = new FarHullWarps(store, new Engine());
            arrive(store, A, HERE, 0, 0);
            Fixed spinningUp = new Fixed(true, 0, 0, -2, 1, 1, 0);
            warps.start(A, spinningUp, false, at(1));
            warps.frame(at(1), 1);
            spinningUp.offsets = null; // called off and run back, her motion is over
            assertTrue(warps.frame(at(1.5), 2).isEmpty());
            assertFalse(warps.moving(A));
            assertFalse(warps.skips(store.hull(A).orElseThrow(), at(1.6)), "she is still there, and drawn there");
            warps.start(A, new Fixed(true, 0, 0, 0, 1, 1, 0), false, at(2));
            warps.clear(); // a reset or a dimension change
            assertFalse(warps.moving(A));
            assertTrue(warps.idle());
        }
    }

    @Nested
    class Arriving {
        @Test
        void theEventFirstSheIsHiddenUntilHerArrivalStarts() {
            FarHullStore store = new FarHullStore();
            FarHullWarps warps = new FarHullWarps(store, new Engine());
            assertTrue(warps.find(HERE.x(), HERE.y(), HERE.z(), true, at(10)).isEmpty(), "not here yet");
            arrive(store, A, HERE, 10.1, FarHullEntry.DISCONTINUOUS | FarHullEntry.ARRIVED);
            FarHullStore.Hull hull = store.hull(A).orElseThrow();
            assertTrue(warps.skips(hull, at(10.1)), "come, but not to stand at rest before her arrival plays");
            assertTrue(warps.keepsFarCopyAway(A, at(10.1)));
            assertEquals(A, warps.find(HERE.x(), HERE.y(), HERE.z(), true, at(10.15)).orElseThrow().id());
            warps.start(A, new Fixed(false, 0, 0, -30, 3, 1, 0), false, at(10.15));
            assertTrue(draws(warps, A, at(10.2), 1), "drawn by her arrival");
            assertTrue(warps.skips(hull, at(10.2)), "and only by it");
        }

        @Test
        void theEventFirstWithoutTheFlagStillHidesHerAndOnlyForAMoment() {
            FarHullStore store = new FarHullStore();
            FarHullWarps warps = new FarHullWarps(store, new Engine());
            warps.find(HERE.x(), HERE.y(), HERE.z(), true, at(10));
            arrive(store, A, HERE, 10.05, 0);
            assertTrue(warps.skips(store.hull(A).orElseThrow(), at(10.1)), "an arrival is awaited where she is");
            // Nobody asks any more (the arrival was dropped) and nothing starts her: she is drawn.
            double after = 10 + FarHullWarps.EXPECT_LINGER_SECONDS + 0.05;
            assertFalse(warps.skips(store.hull(A).orElseThrow(), at(after)));
        }

        @Test
        void theHullFirstSheIsHiddenUntilHerArrivalStarts() {
            FarHullStore store = new FarHullStore();
            FarHullWarps warps = new FarHullWarps(store, new Engine());
            arrive(store, A, HERE, 20, FarHullEntry.DISCONTINUOUS | FarHullEntry.ARRIVED);
            assertTrue(warps.skips(store.hull(A).orElseThrow(), at(20.02)), "jumped into view: wait for the word");
            assertEquals(A, warps.find(HERE.x(), HERE.y(), HERE.z(), true, at(20.1)).orElseThrow().id());
            warps.start(A, new Fixed(false, 0, 0, -30, 3, 1, 0), false, at(20.1));
            assertTrue(draws(warps, A, at(20.12), 1));
        }

        @Test
        void anArrivalBesideAParkedShipDoesNotHideHer() {
            FarHullStore store = new FarHullStore();
            FarHullWarps warps = new FarHullWarps(store, new Engine());
            arrive(store, B, HERE, 0, 0);
            // A ship comes out 25 m off B's beam: within B's 30 m radius, outside her extent (10 m to her side).
            Vector3d beside = new Vector3d(TURNED.transform(new Vector3d(1, 0, 0))).mul(25)
                    .add(HERE.x(), HERE.y(), HERE.z());
            warps.find(beside.x, beside.y, beside.z, true, at(10));
            assertFalse(warps.skips(store.hull(B).orElseThrow(), at(10.1)),
                    "B is not the ship awaited, and must not blink out while it is");
        }

        @Test
        void anAwaitedArrivalDoesNotHideAHullNoEventIsAbout() {
            FarHullStore store = new FarHullStore();
            FarHullWarps warps = new FarHullWarps(store, new Engine());
            warps.find(HERE.x(), HERE.y(), HERE.z(), true, at(10));
            arrive(store, B, new WorldPoint(HERE.x() + 3_000, 80, HERE.z()), 10.05, 0);
            assertFalse(warps.skips(store.hull(B).orElseThrow(), at(10.1)));
        }
    }

    @Nested
    class Handover {
        @Test
        void loadedByTheEngineMidMotionSheIsTheEnginesStillMoving() {
            FarHullStore store = new FarHullStore();
            Engine engine = new Engine();
            FarHullWarps warps = new FarHullWarps(store, engine);
            arrive(store, A, HERE, 0, 0);
            Fixed motion = new Fixed(true, 0, 0, 10, 1.5, 1, 0);
            warps.start(A, motion, false, at(1));
            warps.tick(at(1));
            assertTrue(draws(warps, A, at(1), 1), "the far pass draws her");
            // The engine has her, but with holes: the far pass goes on, and keeps the engine's partial copy away.
            engine.loaded.put(A, 0.5);
            warps.tick(at(1.05));
            assertTrue(draws(warps, A, at(1.05), 2));
            assertTrue(warps.hidesEngineCopy(A));
            assertFalse(engine.moving(A));
            // Whole: the engine is given the same motion, and the far pass stops.
            engine.loaded.put(A, FarHullOwnership.NEAR_COVERAGE);
            assertTrue(warps.tick(at(1.1)), "the engine is asked to draw her again");
            assertSame(motion, engine.moving.get(A), "the same motion, so she is still moving");
            assertFalse(draws(warps, A, at(1.1), 3));
            assertFalse(warps.hidesEngineCopy(A));
        }

        @Test
        void unloadedByTheEngineMidMotionSheIsTheFarPassesStillMoving() {
            FarHullStore store = new FarHullStore();
            Engine engine = new Engine();
            FarHullWarps warps = new FarHullWarps(store, engine);
            arrive(store, A, HERE, 0, 0);
            engine.loaded.put(A, 1.0);
            Fixed motion = new Fixed(true, 0, 0, 10, 1.5, 1, 0);
            assertTrue(engine.start(A, motion));
            warps.start(A, motion, true, at(1));
            warps.tick(at(1));
            assertFalse(draws(warps, A, at(1), 1), "the engine draws her");
            assertFalse(warps.hidesEngineCopy(A));
            // Her snap took the engine's ship out of reach; its motion lingers a while, unloaded.
            engine.loaded.remove(A);
            warps.tick(at(1.05));
            assertTrue(drawsAt(warps, A, HERE, at(1.05), 2), "the far pass draws her, from where she was");
            assertArrayEquals(new double[] {0, 0, 10, 1.5, 1, 0}, warps.frame(at(1.05), 2).get(0).offsets());
        }

        @Test
        void withTheFarPassNotDrawingTheEnginesCopyIsNeverHiddenAndIsGivenHerMotion() {
            // A shader pack, a failure or the warp corridor: the far pass draws nothing, so the engine's partial copy
            // is all there is of her, and must be drawn, and moved.
            FarHullStore store = new FarHullStore();
            Engine engine = new Engine();
            engine.passDraws = false;
            FarHullWarps warps = new FarHullWarps(store, engine);
            arrive(store, A, HERE, 0, 0);
            Fixed motion = new Fixed(true, 0, 0, 10, 1.5, 1, 0);
            assertTrue(warps.start(A, motion, false, at(1)));
            assertFalse(warps.hidesEngineCopy(A), "nobody would draw her");
            engine.loaded.put(A, 0.5);
            warps.tick(at(1.05));
            assertFalse(warps.hidesEngineCopy(A));
            assertSame(motion, engine.moving.get(A), "the engine's partial copy is given her motion");
            // The far pass draws again (the shader pack is off): it takes her back while the engine holds her in part.
            engine.passDraws = true;
            engine.moving.clear();
            warps.tick(at(1.1));
            assertTrue(warps.hidesEngineCopy(A));
        }

        @Test
        void aMotionTheEngineCannotTakeAndTheFarHullDoesNotKnowIsNotStarted() {
            FarHullWarps warps = new FarHullWarps(new FarHullStore(), new Engine());
            assertFalse(warps.start(A, new Fixed(true, 0, 0, 0, 1, 1, 0), false, at(1)));
            assertFalse(warps.moving(A));
            assertTrue(warps.idle());
        }
    }

    @Nested
    class Stealth {
        @Test
        void cloakedDuringHerSpinUpSheGoesFromThePicture() {
            FarHullStore store = new FarHullStore();
            Engine engine = new Engine();
            FarHullWarps warps = new FarHullWarps(store, engine);
            arrive(store, A, HERE, 0, 0);
            warps.start(A, new Fixed(true, -1, 0, -3, 1, 1, 0), false, at(1));
            assertTrue(draws(warps, A, at(1), 1));
            engine.hidden.add(A);
            assertFalse(draws(warps, A, at(1.02), 2), "not drawn the frame she is hidden");
            warps.tick(at(1.05));
            assertFalse(warps.moving(A), "nor held");
            assertTrue(warps.skips(store.hull(A).orElseThrow(), at(1.06)), "nor drawn at rest");
            assertTrue(warps.find(HERE.x(), HERE.y(), HERE.z(), false, at(1.06)).isEmpty());
        }
    }

    @Nested
    class Bounds {
        @Test
        void herBoundsHoldHerStretchedAndFlownHull() {
            FarHullStore store = new FarHullStore();
            FarHullWarps warps = new FarHullWarps(store, new Engine());
            arrive(store, A, HERE, 0, 0);
            double[] o = {0, 0, 2_500, 50, 1, 0.1};
            warps.start(A, new Fixed(true, o), false, at(1));
            FarHullWarps.Moving m = warps.frame(at(1), 1).get(0);
            Matrix4d toWorld = FarHullWarps.toWorld(m.pose(), m.offsets(), new Matrix4d());
            double[] sphere = FarHullWarps.bounds(toWorld, m.shape(), new double[4]);
            Vector3d centre = new Vector3d(sphere[0], sphere[1], sphere[2]);
            // An eye 9 km off her side: the fitted projection's near and far must hold every corner of her.
            Vector3d eye = new Vector3d(TURNED.transform(new Vector3d(1, 0, 0))).mul(9_000)
                    .add(HERE.x(), HERE.y(), HERE.z());
            double distance = centre.distance(eye);
            float[] range = FarHullPass.depthRange(distance - sphere[3], distance + sphere[3], 1);
            double length = 0;
            for (int corner = 0; corner < 8; corner++) {
                Vector3d p = toWorld.transformPosition(new Vector3d(90 + (corner & 1) * 20,
                        60 + (corner >> 1 & 1) * 10, 180 + (corner >> 2 & 1) * 40));
                double d = p.distance(eye);
                assertTrue(p.distance(centre) <= sphere[3] + 1e-6, "corner " + corner + " is in her sphere");
                assertTrue(d >= range[0] && d <= range[1], "corner " + corner + " at " + d + " is in "
                        + range[0] + " to " + range[1]);
                length = Math.max(length, p.distance(centre));
            }
            assertTrue(sphere[3] > 900, "her sphere is her stretched length, not her radius: " + sphere[3]);
            assertTrue(sphere[3] < length + 1e-6 + 1e-3, "and no more");
        }

        @Test
        void whollyBeyondIsHerNearestPointPastNineteenTwentiethsOfTheFarPlane() {
            assertFalse(FarHullPass.wholly(2_850, 3_000));
            assertTrue(FarHullPass.wholly(2_851, 3_000));
        }

        @Test
        void herWarpsLightIsPutInTheRangeHerHullIsDrawnIn() {
            // The warp's light past the end of the view is drawn in the far hulls' range, the rest in the view's; a
            // hull and her own light in different ranges do not hide one another, and her hole cannot cut her. So
            // the light asks for the same nearest point the far pass decides her hull by: her place at rest and her
            // radius, not the event's (whose radius has her bubble's margin and is capped at 512 m).
            FarHullStore store = new FarHullStore();
            Engine engine = new Engine();
            FarHullWarps warps = new FarHullWarps(store, engine);
            arrive(store, A, HERE, 0, 0);
            assertTrue(warps.nearest(A, 0, 0, 0, at(1)).isEmpty(), "in no warp: the event decides");
            warps.start(A, new Fixed(true, 0, 0, 2_000, 50, 1, 0), false, at(1));
            FarHullWarps.Moving m = warps.frame(at(1), 1).get(0);
            double expected = Math.sqrt(HERE.x() * HERE.x() + HERE.y() * HERE.y() + HERE.z() * HERE.z()) - 30;
            assertEquals(expected, FarHullWarps.rest(m.pose(), m.shape(), 0, 0, 0), 1e-6,
                    "her place at rest, less her radius: not her moved, stretched hull");
            assertEquals(expected, warps.nearest(A, 0, 0, 0, at(1)).orElseThrow(), 1e-6);
            // The engine holds her whole and draws her: the far pass does not, and the event decides again.
            engine.loaded.put(A, 1.0);
            warps.tick(at(1.05));
            assertTrue(warps.nearest(A, 0, 0, 0, at(1.06)).isEmpty());
            engine.loaded.remove(A);
            engine.moving.clear();
            warps.tick(at(1.1));
            engine.hidden.add(A);
            assertTrue(warps.nearest(A, 0, 0, 0, at(1.11)).isEmpty(), "hidden: nothing of her decides anything");
        }
    }
}

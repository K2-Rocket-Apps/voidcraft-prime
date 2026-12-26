package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.planet.PlanetTransferPorts.Invocation;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.domain.planet.PlanetTransferPorts.WorkBudget;
import dev.voidcraft.domain.planet.PlanetTransforms;
import dev.voidcraft.domain.ship.ShipTransferPort.Inspection;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetFrames.BodyFrame;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.planet.PlanetTransfer.Direction;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.planet.PlanetTransfer.Manifest;
import dev.voidcraft.model.planet.PlanetTransfer.Request;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class VsShipTransferTest {
    static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    static final DimensionKey SURFACE = new DimensionKey("minecraft", "overworld");
    static final Id ID = new Id(new UUID(0, 39), 1);
    static final TickStamp TICK = new TickStamp(10);
    static final PlanetBinding BINDING = new PlanetBinding(new CelestialKey("voidcraft", "sol/earth"),
            1, SURFACE, 145_000, 5_800, 0, 0);

    @Test
    void surveyCountsActualBlocksWithinEachBudgetAndAcceptsTheLimitAcrossSixteenColumns() {
        // ADR-0170 Amendment 1: 4,096 blocks in 16 occupied columns, an Endeavour-class hull with room to spare.
        Rig rig = new Rig(PlanetTransfer.MAX_HULL_BLOCKS, PlanetTransfer.MAX_COLUMNS);
        assertEquals(Progress.PENDING,
                rig.port.inspect(ID, rig.record.handle(), WorkBudget.cachedOnly(), TICK).progress());
        assertEquals(0, rig.reads);
        Inspection result = rig.inspectAll();
        assertEquals(Progress.READY, result.progress());
        assertEquals(4_096, result.hullBlocks());
        assertEquals(16, result.occupiedColumns());
        assertEquals(64, result.hullFingerprint().length());
        assertEquals(4_096, rig.reads);
        assertEquals(4, rig.ticksInspected, "1,024 cells a tick walk 4,096 cells in four ticks");
        rig.port.inspect(ID, rig.record.handle(), WorkBudget.standard(), new TickStamp(200));
        assertEquals(4_096, rig.reads, "unchanged completed survey is cached");
    }

    @Test
    void rejectsOneBlockOverTheLimitSeventeenColumnsScaledAndConstrainedHullsWithoutInvokingEngine() {
        for (int mode = 0; mode < 5; mode++) {
            Rig rig = new Rig(mode == 0 ? PlanetTransfer.MAX_HULL_BLOCKS + 1 : mode == 1 ? 17 * 16 : 50,
                    mode == 0 ? PlanetTransfer.MAX_COLUMNS : mode == 1 ? 17 : 4);
            if (mode == 2) { rig.scale = 2; }
            if (mode == 3) { rig.constraints = VsTransferConstraints.State.ATTACHED; }
            if (mode == 4) { rig.constraints = VsTransferConstraints.State.UNKNOWN; }
            Inspection result = rig.inspectAll();
            assertEquals(Progress.REFUSED, result.progress(), "case " + mode);
            if (mode < 2) { assertEquals(Fault.CAPACITY, result.fault(), "case " + mode); }
            assertEquals(0, rig.nativeCalls);
            if (mode > 1) { assertEquals(0, rig.reads, "cached refusal must not scan the hull"); }
        }
    }

    @Test
    void nativeActiveSetIncludesEmptyResidentColumnsAndCannotStandInForOccupiedColumns() {
        Rig rig = new Rig(2_374, 12);
        rig.nativeColumns = 30;
        Inspection result = rig.inspectAll();
        assertEquals(Progress.READY, result.progress());
        assertEquals(12, result.occupiedColumns());
        assertEquals(2_374, result.hullBlocks());
        rig.nativeColumns = 65;
        assertEquals(Progress.REFUSED, rig.port.inspect(ID, rig.record.handle(), WorkBudget.cachedOnly(),
                new TickStamp(21)).progress(), "native work must still stay within the total column budget");
    }

    @Test
    void unloadedCellStaysPendingAndAChangedBlockInvalidatesTheWholeSurvey() {
        Rig rig = new Rig(50, 1);
        rig.resident = false;
        assertEquals(Progress.PENDING, rig.inspectAll().progress());
        rig.resident = true;
        String original = rig.inspectAll().hullFingerprint();
        rig.cellState = "minecraft:gold_block";
        rig.version++;
        assertFalse(original.equals(rig.inspectAll().hullFingerprint()));
        assertEquals(0, rig.nativeCalls);
    }

    /** A lamp on a redstone clock, a conduit that glows brighter and darker: something of hers always changes. */
    @Test
    void aLampThatNeverStopsFlippingDoesNotKeepHerFromBeingCounted() {
        Rig rig = new Rig(PlanetTransfer.MAX_HULL_BLOCKS, PlanetTransfer.MAX_COLUMNS);
        int ready = 0;
        for (int tick = 1; tick <= 60; tick++) {
            if (tick % 2 == 0 && !rig.held) { rig.version++; }
            ready += rig.port.inspect(ID, rig.record.handle(), WorkBudget.standard(), new TickStamp(tick)).progress()
                    == Progress.READY ? 1 : 0;
        }
        assertTrue(ready > 40, "counted, and still counted while her destination loads: " + ready + " of 60 ticks");
        assertEquals(Progress.READY, rig.port.fence(ID, rig.record.handle(), rig.record.handle().epoch(), false,
                new TickStamp(61)).progress());
    }

    @Test
    void nothingOfHersWaitsForOneChangeNorOnceSheIsLetGo() {
        Rig rig = new Rig(PlanetTransfer.MAX_HULL_BLOCKS, PlanetTransfer.MAX_COLUMNS);
        for (int tick = 1; tick <= 20; tick++) {
            if (tick == 3) { rig.version++; }
            rig.port.inspect(ID, rig.record.handle(), WorkBudget.standard(), new TickStamp(tick));
            assertFalse(rig.held, "a carpet laid on her deck, tick " + tick);
        }
        for (int tick = 21; tick <= 40; tick++) {
            rig.version++;
            rig.port.inspect(ID, rig.record.handle(), WorkBudget.standard(), new TickStamp(tick));
        }
        assertTrue(rig.held, "she never stopped changing");
        rig.gone = true;
        rig.port.release(ID);
        assertFalse(rig.held, "her crossing was refused, and she may come back");
    }

    @Test
    void duplicateInspectionWithinOneTickCannotMultiplyTheCellBudget() {
        Rig rig = new Rig(PlanetTransfer.MAX_HULL_BLOCKS, PlanetTransfer.MAX_COLUMNS);
        rig.port.inspect(ID, rig.record.handle(), WorkBudget.standard(), TICK);
        rig.port.inspect(ID, rig.record.handle(), WorkBudget.standard(), TICK);
        assertEquals(WorkBudget.MAX_CELLS, rig.reads);
    }

    @Test
    void exactFenceAndCurrentMotionAreRequiredAndNativeCallRunsOnce() {
        Rig rig = new Rig(50, 1);
        Manifest manifest = rig.fence();
        Motion current = rig.motion();
        Motion destination = manifest.request().destination();
        Invocation invocation = new Invocation(manifest, rig.record.handle(), current, destination, TICK.tick());
        assertEquals(Fault.NONE, rig.port.moveOnce(invocation, TICK).fault());
        assertEquals(1, rig.nativeCalls);
        assertEquals(destination, rig.movedTo);
        assertEquals(Fault.CONFLICT, rig.port.moveOnce(invocation, TICK).fault());
        assertEquals(1, rig.nativeCalls);
        assertTrue(rig.record.transferOwned());
        assertEquals(ShipLifecycleState.RECONCILING, rig.record.state());
    }

    @Test
    void nativeExceptionAfterMovingCannotEnableARetry() {
        Rig rig = new Rig(50, 1);
        Manifest manifest = rig.fence();
        Invocation invocation = new Invocation(manifest, rig.record.handle(), rig.motion(),
                manifest.request().destination(), TICK.tick());
        rig.throwAfterMove = true;
        assertThrows(IllegalStateException.class, () -> rig.port.moveOnce(invocation, TICK));
        assertEquals(Fault.CONFLICT, rig.port.moveOnce(invocation, TICK).fault());
        assertEquals(1, rig.nativeCalls);
        assertEquals(SURFACE, rig.inspectAll().motion().orElseThrow().frame().dimension());
    }

    @Test
    void changedHullStaleEpochWrongBindingAndStalePoseCannotInvoke() {
        for (int mode = 0; mode < 5; mode++) {
            Rig rig = new Rig(50, 1);
            Manifest manifest = rig.fence();
            ShipHandle handle = rig.record.handle();
            Motion source = rig.motion();
            if (mode == 0) { rig.version++; }
            if (mode == 1) { handle = manifest.request().expected(); }
            if (mode == 2) { rig.binding = "different-native-hull"; }
            if (mode == 3) { rig.position = new WorldPoint(1, 145_100, 0); }
            if (mode == 4) { rig.constraints = VsTransferConstraints.State.ATTACHED; }
            assertFalse(rig.port.moveOnce(new Invocation(manifest, handle, source,
                    manifest.request().destination(), TICK.tick()), TICK).fault() == Fault.NONE);
            assertEquals(0, rig.nativeCalls, "case " + mode);
        }
    }

    @Test
    void resumeWaitsForIndexesAndRequiresTheActualDestinationDimension() {
        Rig rig = new Rig(50, 1);
        rig.fence();
        ShipHandle fenced = rig.record.handle();
        assertEquals(Progress.REFUSED, rig.port.resume(ID, fenced, SURFACE, TICK).progress());
        assertEquals(Progress.PENDING, rig.port.resume(ID, fenced, SPACE, TICK).progress());
        assertTrue(rig.record.transferOwned());
        rig.indexes = true;
        var acknowledgement = rig.port.resume(ID, fenced, SPACE, TICK);
        assertEquals(Progress.READY, acknowledgement.progress());
        assertEquals(fenced, acknowledgement.handle(), "acknowledgement stays scoped to the completed fence");
        assertTrue(rig.record.handle().supersedes(fenced));
        assertFalse(rig.record.transferOwned());
        rig.port.release(ID);
    }

    /** Her blocks are counted on both sides of the move, so nobody else may change them in between. */
    @Test
    void herBlocksAreHeldStillFromHerFenceUntilSheIsHandedBack() {
        Rig rig = new Rig(50, 1);
        rig.inspectAll();
        assertFalse(rig.held, "until she is fenced she is an ordinary ship");
        Manifest manifest = rig.fence();
        assertTrue(rig.held);
        rig.port.moveOnce(new Invocation(manifest, rig.record.handle(), rig.motion(),
                manifest.request().destination(), TICK.tick()), TICK);
        assertTrue(rig.held, "she is counted again after the move");
        ShipHandle fenced = rig.record.handle();
        rig.port.resume(ID, fenced, SURFACE, TICK);
        assertTrue(rig.held, "her indexes are not ready yet");
        rig.indexes = true;
        assertEquals(Progress.READY, rig.port.resume(ID, fenced, SURFACE, TICK).progress());
        assertFalse(rig.held);
        rig.port.release(ID);
        assertFalse(rig.held);
    }

    @Test
    void aHullFoundAfterARestartIsHeldStillToo() {
        Rig rig = new Rig(50, 1, false);
        rig.port.fence(ID, rig.record.handle(), new ShipEpoch(900), true, TICK);
        assertTrue(rig.held);
    }

    @Test
    void recoveryFencesANewlyDiscoveredHullAtTheDurableFloorAndNeverAuthorizesMove() {
        Rig rig = new Rig(50, 1, false);
        ShipHandle original = rig.record.handle();
        assertEquals(Progress.READY, rig.port.fence(ID, original, new ShipEpoch(900), true, TICK).progress());
        assertEquals(new ShipEpoch(900), rig.record.handle().epoch());
        assertEquals(ShipLifecycleState.RECONCILING, rig.record.state());
        assertEquals(Progress.READY, rig.inspectAll().progress());
        assertThrows(IllegalStateException.class, () -> rig.port.release(ID));
        assertEquals(0, rig.nativeCalls);
    }

    @Test
    void temporaryAbsenceFromNativeLoadedSetKeepsResumePendingWithoutDroppingTheFence() {
        Rig rig = new Rig(50, 1);
        rig.fence();
        ShipHandle fenced = rig.record.handle();
        rig.available = false;
        assertEquals(Progress.PENDING, rig.port.resume(ID, fenced, SPACE, TICK).progress());
        assertTrue(rig.record.transferOwned());
        assertEquals(fenced, rig.record.handle());
    }

    @Test
    void foreignRequestAndOffThreadCallsCannotReplaceTheSingleOperation() throws InterruptedException {
        Rig rig = new Rig(50, 1);
        rig.inspectAll();
        assertEquals(Progress.REFUSED, rig.port.inspect(new Id(ID.journal(), 2), rig.record.handle(),
                WorkBudget.standard(), TICK).progress());
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread other = new Thread(() -> {
            try { rig.port.inspect(ID, rig.record.handle(), WorkBudget.standard(), TICK); }
            catch (Throwable e) { failure.set(e); }
        });
        other.start(); other.join();
        assertTrue(failure.get() instanceof IllegalStateException);
    }

    static final class Rig implements VsShipTransfer.Host {
        final VsShipRecord record;
        final VsShipTransfer port = new VsShipTransfer(this);
        final int count;
        final int columns;
        int nativeColumns;
        final List<ShipLifecycleTransition> transitions = new ArrayList<>();
        int reads;
        int nativeCalls;
        int ticksInspected;
        long version;
        double scale = 1;
        boolean resident = true;
        boolean available = true;
        boolean indexes;
        boolean throwAfterMove;
        boolean held;
        boolean gone;
        String cellState = "minecraft:stone";
        String binding = "vs-2.4.11/700";
        DimensionKey dimension = SPACE;
        WorldPoint position = new WorldPoint(0, 145_100, 0);
        Motion movedTo;
        VsTransferConstraints.State constraints = VsTransferConstraints.State.CLEAR;

        Rig(int count, int columns) { this(count, columns, true); }
        Rig(int count, int columns, boolean active) {
            this.count = count; this.columns = columns; this.nativeColumns = columns;
            record = new VsShipRecord(new ShipKey(39), 700, SPACE, 8, new TickStamp(0));
            record.transitionTo(ShipLifecycleState.DISCOVERED,
                    LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(1));
            if (active) {
                record.transitionTo(ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, new TickStamp(2));
            }
        }
        Motion motion() {
            if (movedTo != null) { return movedTo; }
            return new Motion(new ShipFrame(dimension, new ModelPoint(29_000_001, 64, -29_000_003),
                    position, Rotation.ofAxisAngle(1, 2, 3, 0.8), scale),
                    new WorldVector(3, -4, 12), new WorldVector(0.1, 0.2, 0.3));
        }
        @Override public VsShipRecord record(ShipKey key) {
            return record.key().equals(key) && !gone ? record : null;
        }
        @Override public VsShipTransfer.Sample sample(VsShipRecord ignored) {
            if (!available) { return null; }
            return new VsShipTransfer.Sample(motion(), BlockRegion.between(new BlockCell(0, 0, 0),
                    new BlockCell(columns * 16 - 1, (count - 1) / (columns * 128), 7)),
                    nativeColumns, version, binding, constraints);
        }
        @Override public String cell(DimensionKey world, BlockCell at) {
            reads++;
            if (!resident) { return null; }
            int index = at.x() + columns * 16 * (at.z() + 8 * at.y());
            return index < count ? cellState : "";
        }
        @Override public void publish(ShipLifecycleTransition transition) { transitions.add(transition); }
        @Override public boolean indexesReady(ShipHandle handle) { return indexes; }
        @Override public void release(VsShipRecord ignored) { }
        @Override public void still(VsShipRecord ignored) { held = true; }
        @Override public void hold(VsShipRecord ignored) { held = true; }
        @Override public void letGo() { held = false; }
        @Override public void move(VsShipRecord ignored, Motion destination) {
            nativeCalls++; movedTo = destination; dimension = destination.frame().dimension();
            if (throwAfterMove) { throw new IllegalStateException("native moved then threw"); }
        }
        Inspection inspectAll() {
            Inspection result = null;
            for (int i = 0; i < 10; i++) {
                result = port.inspect(ID, record.handle(), WorkBudget.standard(), new TickStamp(10 + i));
                ticksInspected++;
                assertTrue(result.usage().cells() <= WorkBudget.MAX_CELLS);
                if (result.progress() != Progress.PENDING || !resident) { break; }
            }
            return result;
        }
        Manifest fence() {
            Inspection inspection = inspectAll();
            assertEquals(Progress.READY, inspection.progress());
            ShipHandle before = record.handle();
            var relative = PlanetTransforms.captureAssisted(BINDING, new BodyFrame(BINDING.body(), SPACE, 10,
                    WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO), motion(), false);
            Motion destination = new Motion(PlanetTransforms.surfaceFrame(BINDING, relative),
                    relative.linearVelocity(), relative.angularVelocity());
            Request request = new Request(ID, before, binding, BINDING, Direction.DESCEND,
                    motion(), destination, relative, 10);
            var fenced = port.fence(ID, before, before.epoch(), false, TICK);
            assertEquals(Progress.READY, fenced.progress());
            return new Manifest(request, "ab".repeat(32), fenced.handle(), inspection.hullBlocks(),
                    inspection.occupiedColumns(), inspection.hullFingerprint(), List.of(), List.of());
        }
    }
}

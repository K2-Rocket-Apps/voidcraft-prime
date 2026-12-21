package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CollisionMaterialPort;
import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.collision.CollisionWitnessTracker;
import dev.voidcraft.domain.collision.ContactCrushPlanner;
import dev.voidcraft.domain.collision.ContactCrushView;
import dev.voidcraft.domain.collision.ContactEpisodeBook;
import dev.voidcraft.domain.collision.ContactSliceCoordinator;
import dev.voidcraft.domain.collision.ContactSliceJournal;
import dev.voidcraft.domain.collision.GroundContactColumns;
import dev.voidcraft.domain.collision.GroundCrashDriver;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.ContactDamageRequest;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.surface.SurfaceCellState;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.collision.CollisionCalibration;
import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionDimension;
import dev.voidcraft.model.collision.CollisionGate;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageOccupant;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.domain.collision.ContactCrushView.Revision;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Issue #651 (B4): a ground crash from the episode book through P7 and P8 to the hull's blocks. */
class GroundCrashDriverIntegrationTest {
    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final BlockTypeId STONE = new BlockTypeId("minecraft", "stone");
    private static final ShipFrame FRAME = new ShipFrame(FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN,
            new WorldPoint(0, 64, 0), Rotation.IDENTITY, 1);
    private static final InertiaTensor INERTIA = InertiaTensor.rowMajor(1000, 0, 0, 0, 1000, 0, 0, 0, 1000);
    private static final CollisionCalibration CALIBRATION = new CollisionCalibration(1, 1, 1000, 1 << 24);

    private static CollisionConfig config(boolean gate, boolean calibrated) {
        return new CollisionConfig(gate ? EnumSet.of(CollisionGate.SHIP_TERRAIN_DAMAGE)
                : EnumSet.noneOf(CollisionGate.class), EnumSet.allOf(CollisionDimension.class),
                CollisionConfig.GATES_OFF.caps(), calibrated ? Optional.of(CALIBRATION) : Optional.empty());
    }

    private Rig excavator(double speed) {
        return new Rig(new CollisionConfig(EnumSet.of(CollisionGate.SHIP_TERRAIN_DAMAGE,
                CollisionGate.TERRAIN_DEFORMATION), EnumSet.allOf(CollisionDimension.class),
                CollisionConfig.GATES_OFF.caps(), Optional.of(CALIBRATION)), speed, 100_000);
    }

    @Test
    void retiredShardCannotReopenAnUnprunedCheckpoint() throws Exception {
        var rig = new Rig(config(true, true), 100, 100_000);
        rig.driver.limitRangeSlice(2);
        rig.crash();
        rig.tick();
        assertTrue(!ContactSliceJournal.recover(List.of(), rig.receipts.values()).isEmpty());
        var writes = new java.util.ArrayList<ContactSliceJournal.Entry>();
        ContactSliceJournal journal = new ContactSliceJournal() {
            public void write(Entry entry) { writes.add(entry); }
            public void remove(Key key) { throw new IllegalStateException("interrupted before prune"); }
        };
        var empty = new ContactEpisodeBook.ShardWrite(rig.ship, List.of(), Map.of());
        journal.beforeShard(empty, rig.receipts.values());
        writes.forEach(entry -> rig.receipts.put(entry.key(), entry));
        assertTrue(ContactSliceJournal.recover(List.of(), rig.receipts.values()).isEmpty());
    }

    @Test
    void offsetKeelPaysForAllOverlappingGroundCellsOnceAcrossSharedSeams() {
        Rig rig = excavator(120);
        rig.shift = .375;
        rig.crash();
        rig.tick();
        var slice = rig.episodeOrRecent().slices().get(0);
        assertEquals(32 * 256_000L, slice.consumedB());
        assertEquals(slice.consumedA() + slice.consumedB(), rig.episodeOrRecent().ledger().consumed());
        assertEquals(32, rig.dug.size());
        for (int x = -1; x <= 2; x++) {
            for (int z = -1; z <= 2; z++) {
                assertTrue(rig.dug.contains(new BlockCell(x, 63, z)));
                assertTrue(rig.dug.contains(new BlockCell(x, 62, z)));
            }
        }
    }

    @Test
    void simultaneousSeparatedKeelContactsShareTheOpeningWorkAndBothReachStone() {
        Rig single = excavator(120);
        single.crash();
        single.tick();
        for (double slope : new double[] {0, .000076}) {
            Rig rig = excavator(120);
            rig.extra = 2;
            rig.slope = slope;
            rig.crash();
            rig.tick();
            var event = rig.episodeOrRecent();
            assertEquals(2, event.patches().size());
            assertEquals(single.episodeOrRecent().ledger().generated(), event.ledger().generated());
            assertTrue(rig.dug.contains(new BlockCell(2, 63, 0)), rig.dug::toString);
            assertTrue(rig.dug.contains(new BlockCell(2, 62, 0)));
            assertEquals(20, rig.dug.size());
            var slice = event.slices().get(0);
            assertEquals(20 * 256_000L, slice.consumedB());
            assertEquals(slice.consumedA() + slice.consumedB(), event.ledger().consumed());
        }
    }

    @Test
    void revalidatedEarlierRidgeEntrySharesOnlyItsConfirmedResponse() {
        Rig rig = excavator(120);
        rig.extra = 2;
        rig.previousEntry = true;
        rig.slope = .000076;
        rig.crash();
        rig.tick();
        var event = rig.episodeOrRecent();
        assertEquals(2, event.patches().size());
        assertTrue(rig.dug.contains(new BlockCell(2, 63, 0)), rig.dug::toString);
        assertEquals(20 * 256_000L, event.slices().get(0).consumedB());
    }

    @Test
    void aProtectedExtraContactDoesNotSpendItsRayOrPermitExcavationBehindIt() {
        Rig rig = excavator(120);
        rig.extra = 2;
        rig.denied.add(new BlockCell(2, 63, 0));
        rig.crash();
        rig.tick();
        assertEquals(18, rig.dug.size());
        assertTrue(!rig.dug.contains(new BlockCell(2, 62, 0)));
        assertEquals(18 * 256_000L, rig.episodeOrRecent().slices().get(0).consumedB());
    }

    @Test
    void anotherWitnessOnAnAlreadyMeasuredColumnCannotWidenTheExcavation() {
        Rig rig = excavator(120);
        rig.extra = 1;
        rig.crash();
        rig.tick();
        assertEquals(18, rig.dug.size());
        assertEquals(18 * 256_000L, rig.episodeOrRecent().slices().get(0).consumedB());
    }

    @Test
    void aWholeResponseInsideOneServerTickStillSharesItsOpeningWorkWithStone() {
        // Flight 16 recorded admission, separation and the opening receipt in tick 326.
        Rig rig = excavator(120);
        rig.clearWithinReport = true;
        rig.crash();
        assertTrue(rig.episodeOrRecent().separated());
        rig.tick();
        var slice = rig.episodeOrRecent().slices().get(0);
        assertEquals(18 * 256_000L, slice.consumedB());
        assertEquals(slice.consumedA() + slice.consumedB(), rig.episodeOrRecent().ledger().consumed());
        assertEquals(18, rig.dug.size());
    }

    @Test
    void evenAnOpeningStrikeThatAlreadyClearedMustRespectALateVeto() {
        Rig rig = excavator(120);
        rig.clearWithinReport = true;
        rig.crash();
        rig.driver.resolve(rig.world.tick());
        assertTrue(rig.dug.isEmpty());
        rig.denied.add(new BlockCell(0, 63, 0));
        rig.driver.commit(rig.world.tick());
        var slice = rig.episodeOrRecent().slices().get(0);
        assertEquals(16 * 256_000L, slice.consumedB());
        assertEquals(2 * 256_000L, slice.refused());
        assertTrue(!rig.dug.contains(new BlockCell(0, 62, 0)));
    }

    @Test
    void aSeparatedContactCannotExcavateReplacementGroundOnALaterTick() {
        Rig rig = excavator(120);
        rig.clearWithinReport = true;
        rig.crash();
        assertTrue(rig.episodeOrRecent().separated());
        rig.world.advanceTick();
        rig.tick();
        assertTrue(rig.dug.isEmpty());
    }

    @Test
    void aTwoMetreIntrusionPaysForTwoLayersOfRockInsideTheActualKeel() {
        Rig rig = excavator(120);
        rig.crash();
        rig.tick();
        var slice = rig.episodeOrRecent().slices().get(0);
        assertEquals(18 * 256_000L, slice.consumedB());
        assertTrue(slice.consumedA() > 0);
        assertEquals(slice.consumedA() + slice.consumedB(), rig.episodeOrRecent().ledger().consumed());
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                assertTrue(rig.dug.contains(new BlockCell(x, 63, z)));
                assertTrue(rig.dug.contains(new BlockCell(x, 62, z)));
            }
        }
        assertEquals(18, rig.dug.size());
        rig.driver.commit(rig.world.tick());
        assertEquals(18, rig.dug.size());
    }

    @Test
    void aPitchedKeelReachesRockAcrossTheClearanceBeforeTheContactPlane() {
        // Flight layerh: two centroids still had 6.7 mm and 27.9 mm of clearance.
        assertTiltedExcavation(.25);
    }

    @Test
    void aPitchedKeelAtTheGridBoundaryStillFindsTheRockUnderEachColumn() {
        assertTiltedExcavation(0);
    }

    private void assertTiltedExcavation(double offset) {
        Rig rig = excavator(120);
        rig.offset = offset;
        rig.tilt = .02;
        rig.crash();
        rig.tick();
        assertTrue(rig.dug.contains(new BlockCell(1, 63, 0)), rig.dug::toString);
        assertTrue(rig.dug.contains(new BlockCell(1, 62, 0)), rig.dug::toString);
        assertTrue(!rig.dug.contains(new BlockCell(1, 61, 0)));
        assertEquals(256_000L * rig.dug.size(), rig.episodeOrRecent().slices().get(0).consumedB());
    }

    @Test
    void aHullNormalAtTheRidgeStillLetsEachCentroidReachTheTerrainFace() {
        // Ridge flight 5: contact on the terrain voxel face, SAT normal tilted by 0.0237 rad.
        // Rotate the impact onto the ground and retain the tilt between the hull and the world.
        Rig rig = excavator(138);
        rig.tilt = Math.asin(.02370123378470349);
        rig.hullNormal = true;
        rig.geology.put(new BlockCell(1, 63, 0), Sample.EMPTY);
        rig.crash();
        rig.tick();
        assertTrue(rig.dug.contains(new BlockCell(0, 63, 0)), rig.dug::toString);
        assertTrue(rig.dug.contains(new BlockCell(0, 62, 0)), rig.dug::toString);
        assertTrue(!rig.dug.contains(new BlockCell(1, 62, 0)), rig.dug::toString);
        assertEquals(256_000L * rig.dug.size(), rig.episodeOrRecent().slices().get(0).consumedB());
    }

    @Test
    void airBeyondTheWitnessPlaneStillStopsTheExcavationRay() {
        Rig rig = excavator(120);
        rig.tilt = .02;
        rig.geology.put(new BlockCell(1, 63, 0), Sample.EMPTY);
        rig.crash();
        rig.tick();
        assertTrue(!rig.dug.contains(new BlockCell(1, 62, 0)));
    }

    @Test
    void overlappingRaysCannotCutAProtectedTileOrChargeTwiceForItsBacking() {
        Rig rig = excavator(120);
        rig.shift = .375;
        rig.denied.add(new BlockCell(0, 63, 0));
        rig.crash();
        rig.driver.resolve(rig.world.tick());
        assertTrue(rig.dug.isEmpty());
        rig.denied.add(new BlockCell(1, 63, 1));
        rig.driver.commit(rig.world.tick());
        assertEquals(28, rig.dug.size());
        for (int y = 62; y <= 63; y++) {
            assertTrue(!rig.dug.contains(new BlockCell(0, y, 0)));
            assertTrue(!rig.dug.contains(new BlockCell(1, y, 1)));
        }
        var slice = rig.episodeOrRecent().slices().get(0);
        assertEquals(28 * 256_000L, slice.consumedB());
        assertEquals(2 * 256_000L, slice.refused());
        assertEquals(slice.consumedA() + slice.consumedB(), rig.episodeOrRecent().ledger().consumed());
    }

    @Test
    void aProtectedColumnOrARevocationBetweenPlanningAndCommitShieldsItsBacking() {
        Rig rig = excavator(120);
        rig.denied.add(new BlockCell(0, 63, 0));
        rig.crash();
        rig.driver.resolve(rig.world.tick());
        assertTrue(rig.dug.isEmpty());
        rig.denied.add(new BlockCell(1, 63, 1));
        rig.driver.commit(rig.world.tick());
        assertEquals(14, rig.dug.size());
        assertTrue(rig.dug.stream().noneMatch(cell -> cell.x() == cell.z() && cell.x() >= 0));
        var slice = rig.episodeOrRecent().slices().get(0);
        assertEquals(14 * 256_000L, slice.consumedB());
        assertEquals(2 * 256_000L, slice.refused());
    }

    @Test
    void openingReservationRetryDoesNotDropExcavation() {
        Rig rig = excavator(120);
        rig.crash();
        rig.failWrite = true;
        rig.tick();
        assertEquals(0, rig.dug.size());
        rig.failWrite = false;
        rig.tick();
        assertEquals(18, rig.dug.size(), rig.driver.recent().toString());
    }

    @Test
    void naturalCanopyAndRockBehindItEachRequireTheirOwnWork() {
        // Ridge 18b. Every one of the six occupied first reads was spruce leaves.
        Rig rig = excavator(120);
        var leaves = new Sample(new BlockTypeId("minecraft", "spruce_leaves"), true, .2, .2);
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                rig.geology.put(new BlockCell(x, 63, z), leaves);
            }
        }
        rig.crash();
        rig.tick();
        var slice = rig.episodeOrRecent().slices().get(0);
        assertEquals(18, rig.dug.size());
        assertEquals(9 * (120_200L + 256_000L), slice.consumedB());
        assertEquals(slice.consumedA() + slice.consumedB(), rig.episodeOrRecent().ledger().consumed());
    }

    @Test
    void noCutThroughProtectedReplacedOrUnrecognisedFoliage() {
        Rig rig = excavator(120);
        var oak = new Sample(new BlockTypeId("minecraft", "oak_leaves"), true, .2, .2);
        var other = new Sample(new BlockTypeId("mod", "oak_leaves"), true, .2, .2);
        rig.geology.put(new BlockCell(-1, 63, 0), other);
        rig.geology.put(new BlockCell(0, 63, 0), oak);
        rig.geology.put(new BlockCell(1, 63, 0), oak);
        rig.crash();
        rig.driver.resolve(rig.world.tick());
        rig.denied.add(new BlockCell(0, 63, 0));
        rig.geology.put(new BlockCell(1, 63, 0), other);
        rig.driver.commit(rig.world.tick());
        assertEquals(12, rig.dug.size());
        assertTrue(rig.dug.stream().noneMatch(cell -> cell.z() == 0));
        assertEquals(2 * (120_200L + 256_000L), rig.episodeOrRecent().slices().get(0).refused());
    }

    @Test
    void replacementUnknownConstructionAndBedrockAreNeverExcavated() {
        Rig rig = excavator(120);
        rig.geology.put(new BlockCell(0, 63, 0), new Sample(new BlockTypeId("minecraft", "bedrock"), true, -1, 0));
        rig.geology.put(new BlockCell(1, 63, 0), new Sample(new BlockTypeId("mod", "machine"), true, 1, 0));
        rig.crash();
        rig.driver.resolve(rig.world.tick());
        rig.geology.put(new BlockCell(-1, 63, 0), new Sample(new BlockTypeId("minecraft", "dirt"), true, 1, 0));
        rig.driver.commit(rig.world.tick());
        assertEquals(12, rig.dug.size());
        assertTrue(rig.dug.stream().noneMatch(cell -> cell.z() == 0));
    }

    @Test
    void aLevelSlidingFootprintCutsTheLeadingEdgeWithoutChargingTheSameRockTwice() {
        var cfg = new CollisionConfig(EnumSet.of(CollisionGate.SHIP_TERRAIN_DAMAGE,
                CollisionGate.SCRAPE_DAMAGE, CollisionGate.TERRAIN_DEFORMATION),
                EnumSet.allOf(CollisionDimension.class), CollisionConfig.GATES_OFF.caps(), Optional.of(CALIBRATION));
        for (int sign : List.of(-1, 1)) {
            Rig rig = new Rig(cfg, 1.5, 100_000);
            rig.crash();
            rig.tick();
            rig.slide(sign * 120, sign * 80, 300_000, 0);
            rig.tick();
            assertEquals(15, rig.dug.size(), rig.driver.describe());
            assertEquals(15, Set.copyOf(rig.dug).size());
            for (int x = -1; x <= 3; x++) {
                for (int z = -1; z <= 1; z++) {
                    assertTrue(rig.dug.contains(new BlockCell(sign * x, 63, z)));
                }
            }
            assertEquals(15 * 86_800L, rig.episodeOrRecent().slices().stream()
                    .mapToLong(EpisodeRecord.Slice::consumedB).sum());
        }
    }

    @Test
    void aSlidingFootprintCutsTheLeadingEdgeWithoutChargingTheSameRockTwice() {
        var cfg = new CollisionConfig(EnumSet.of(CollisionGate.SHIP_TERRAIN_DAMAGE,
                CollisionGate.SCRAPE_DAMAGE, CollisionGate.TERRAIN_DEFORMATION),
                EnumSet.allOf(CollisionDimension.class), CollisionConfig.GATES_OFF.caps(), Optional.of(CALIBRATION));
        for (int sign : List.of(-1, 1)) {
            Rig rig = new Rig(cfg, 1.5, 100_000);
            rig.crash();
            rig.tick();
            rig.slide(sign * 120, sign * 80, 300_000);
            rig.tick();
            assertEquals(15, rig.dug.size(), rig.driver.describe());
            assertEquals(15, Set.copyOf(rig.dug).size());
            for (int x = -1; x <= 3; x++) {
                for (int z = -1; z <= 1; z++) {
                    assertTrue(rig.dug.contains(new BlockCell(sign * x, 63, z)));
                }
            }
            assertEquals(15 * 86_800L, rig.episodeOrRecent().slices().stream()
                    .mapToLong(EpisodeRecord.Slice::consumedB).sum());
        }
    }

    @Test
    void aCommittedGroundSliceNeverReexcavatesAfterAReboot() throws Exception {
        Rig rig = excavator(120);
        rig.crash();
        rig.tick();
        long paid = rig.episodeOrRecent().ledger().consumed();
        assertEquals(18, rig.dug.size());
        rig.restart();
        rig.dug.clear(); // replacement terrain in the same place
        rig.tick();
        assertTrue(rig.dug.isEmpty());
        assertTrue(rig.episodeOrRecent().ledger().consumed() >= paid);
    }

    @Test
    void excavationRequiresBothWorkAndAnOperatorGrant() {
        for (Rig rig : List.of(new Rig(config(true, true), 120, 100_000), excavator(2),
                new Rig(config(true, false), 120, 100_000))) {
            rig.crash();
            rig.tick();
            assertTrue(rig.dug.isEmpty());
        }
    }

    @Test
    void aHardLandingCrushesTheKeelAndSettlesExactlyTheWorkItUsed() {
        Rig rig = new Rig(config(true, true), 60, 20_000);
        var cues = new dev.voidcraft.domain.collision.CollisionCueBook();
        rig.driver.cues(cues);
        var impacts = new java.util.ArrayList<dev.voidcraft.domain.collision.ImpactReport>();
        rig.driver.useImpacts(impacts::add);
        rig.crash();
        EpisodeRecord before = rig.episode();
        long pending = before.ledger().pending();
        assertTrue(pending > 0, "the crash generated work");
        rig.tick();
        EpisodeRecord after = rig.episode();
        assertTrue(after.ledger().consumed() > 0, rig.driver.describe());
        assertEquals(pending, after.ledger().pending() + after.ledger().consumed() + after.ledger().releasedTotal()
                - before.ledger().releasedTotal(), "work is conserved");
        int blocks = rig.world.placedBlocks(rig.ship).size();
        assertTrue(blocks < 75,
                "the keel lost plating: " + blocks + " blocks, " + rig.driver.recent());
        assertTrue(rig.driver.describe().contains("committed=1"), rig.driver.describe());
        var slice = after.slices().get(0);
        assertEquals(EpisodeRecord.SliceState.COMMITTED, slice.state());
        assertTrue(slice.euA() > 0);
        assertEquals(1, slice.calibrationVersion());
        // Every crushed cell is in the witnessed keel layer or above it, never outside the hull.
        rig.driver.recent().forEach(outcome -> assertTrue(outcome.cells() >= 0));
        // Issue #683 (E1): one committed slice is one crush cue at the keel, facing down out of the hull.
        var shown = cues.drain();
        assertEquals(1, shown.size(), cues.describe());
        var cue = shown.get(0);
        assertEquals(dev.voidcraft.model.collision.CollisionCue.Kind.CRUSH, cue.kind());
        assertEquals(rig.handle.ship(), cue.ship());
        assertEquals(-1, cue.normal().y(), 1e-9);
        assertTrue(cue.anchor().y() >= 0 && cue.anchor().y() < 3, "at the keel: " + cue.anchor());
        assertTrue(cues.drain().isEmpty(), "drained once");
        // Issue #685 (E3): the Helm is answered once, through her keel, at the measured closing speed.
        assertEquals(1, impacts.size(), impacts.toString());
        var impact = impacts.get(0);
        assertEquals(rig.handle.ship(), impact.ship());
        assertEquals("IMPACT: VENTRAL HULL 60.0 m/s", impact.words());
        assertEquals(after.ledger().consumed(), impact.joules());
    }

    @Test
    void elasticReboundAndGentleSettlingHaveNoDeformationWork() {
        for (double speed : List.of(2.0, 60.0)) {
            Rig rig = new Rig(config(true, true), speed, 20_000);
            rig.crash(speed == 2 ? 0 : speed);
            rig.tick();
            assertEquals(75, rig.world.placedBlocks(rig.ship).size());
            var ledger = rig.episodeOrRecent().ledger();
            assertEquals(0, ledger.consumed());
            assertEquals(ledger.generated(), ledger.releasedTotal());
        }
    }

    @Test
    void committedWaveRestartsWithoutTheOriginalWitnessOrReplayingTheKeel() throws Exception {
        var control = new Rig(config(true, true), 100, 100_000);
        var rebooted = new Rig(config(true, true), 100, 100_000);
        for (Rig rig : List.of(control, rebooted)) {
            rig.driver.limitRangeSlice(2);
            rig.crash();
            rig.tick();
            long first = rig.episode().ledger().consumed();
            assertTrue(first > 0);
            rig.tick();
            assertEquals(first, rig.episode().ledger().consumed(), "awaiting surface publication");
            if (rig == rebooted) {
                rig.restart();
                rig.driver.limitRangeSlice(2);
                assertEquals(first, rig.episode().ledger().consumed());
            }
            for (int step = 2; step < 120; step++) {
                rig.revision = new ContactCrushView.Revision(1, step);
                rig.tick();
            }
            var ledger = rig.episodeOrRecent().ledger();
            assertTrue(ledger.consumed() > first, rig.driver.recent().toString());
            assertEquals(0, ledger.pending() + ledger.reserved());
            assertEquals(ledger.generated(), ledger.consumed() + ledger.releasedTotal());
        }
        assertEquals(control.episodeOrRecent().ledger(), rebooted.episodeOrRecent().ledger());
        assertEquals(control.world.placedBlocks(control.ship), rebooted.world.placedBlocks(rebooted.ship));
    }

    @Test
    void recoveringTheFirstCommittedJournalWithoutAShardKeepsTheNextWave() {
        var rig = new Rig(config(true, true), 100, 100_000);
        rig.driver.limitRangeSlice(2);
        rig.crash();
        rig.tick();
        var first = rig.episode();
        long paid = first.ledger().consumed();
        assertTrue(paid > 0);
        var journals = rig.receipts.values();
        rig.book = new ContactEpisodeBook(2, Set.of());
        rig.book.rehydrate(ContactSliceJournal.recover(List.of(), journals),
                ContactSliceJournal.probe(journals, List.of()), rig.world.tick().tick());
        rig.bindDriver();
        assertEquals(first.nextSlice(), rig.episode().nextSlice());
        assertEquals(paid, rig.episode().ledger().consumed());
        assertEquals(0, rig.episode().ledger().reserved());
        for (int step = 2; step < 10; step++) {
            rig.revision = new ContactCrushView.Revision(1, step);
            rig.tick();
        }
        assertTrue(rig.episodeOrRecent().ledger().consumed() > paid);
    }

    private static CollisionConfig scrapes() {
        return new CollisionConfig(EnumSet.of(CollisionGate.SHIP_TERRAIN_DAMAGE, CollisionGate.SCRAPE_DAMAGE),
                EnumSet.allOf(CollisionDimension.class), CollisionConfig.GATES_OFF.caps(), Optional.of(CALIBRATION));
    }

    private static CollisionConfig paged(CollisionConfig base, int cells) {
        var c = base.caps();
        var caps = new dev.voidcraft.model.collision.CollisionCaps(c.maxJoulesPerEpisode(), cells,
                c.maxPendingEpisodesPerShip(), c.maxPendingEpisodesServer(), c.maxImpactSpeed(), c.shockPermille());
        return new CollisionConfig(base.gates(), base.dimensions(), caps, Optional.of(CALIBRATION));
    }

    @Test
    void aSingleCellPageKeepsTheRestOfTheMeasuredFaceAheadOfTheBacking() {
        var base = config(true, true);
        var cfg = paged(base, 1);
        Rig rig = new Rig(cfg, 180, 20_000);
        rig.crash();
        rig.tick();
        var progress = rig.book.drainDirty().get(0).episodes().get(0).progress().orElseThrow();
        for (var side : List.of(progress.a().orElseThrow())) {
            assertTrue(side.opening(), side.toString());
            assertEquals(8, side.layer(), rig.driver.recent() + " " + side);
            assertEquals(8, side.waiting().stream().limit(8).map(cut -> cut.cell()).distinct().count());
        }
    }

    @Test
    void aSmallPageCannotMultiplyScrapePressure() {
        assertEquals(scrapePressure(9), scrapePressure(1), 1e-5);
    }

    private static double scrapePressure(int cells) {
        var base = scrapes();
        var cfg = paged(base, cells);
        Rig rig = new Rig(cfg, 1.5, 20_000);
        rig.crash();
        for (int i = 0; i < 4; i++) {
            rig.tick();
        }
        for (int step = 0; step < 20 && rig.scrapePressures.isEmpty(); step++) {
            rig.slide(30 - step, 29 - step, 20_000 * 9.81 * 0.05 * 12);
            rig.tick();
        }
        assertTrue(!rig.scrapePressures.isEmpty(), rig.driver.recent().toString());
        return rig.scrapePressures.get(0);
    }

    @Test
    void aBellySlideWearsTheKeelLayerAndNothingAboveIt() {
        Rig rig = new Rig(scrapes(), 1.5, 20_000);
        var cues = new dev.voidcraft.domain.collision.CollisionCueBook();
        rig.driver.cues(cues);
        rig.crash();
        for (int tick = 0; tick < 4; tick++) {
            rig.tick();
        }
        cues.drain();
        int intact = rig.state.integrityCount(rig.ship);
        for (int step = 0; step < 20; step++) {
            rig.slide(30 - step, 29 - step, 20_000 * 9.81 * 0.05 * 12); // a hard belly slide: 12 g on the keel
            rig.tick();
        }
        assertTrue(rig.driver.describe().contains("scrapes="), rig.driver.describe());
        assertTrue(!rig.driver.describe().contains("scrapes=0"), rig.driver.describe() + " " + rig.driver.recent());
        assertTrue(rig.state.integrityCount(rig.ship) > intact, "the keel wore: " + rig.driver.recent());
        for (var entry : rig.state.snapshotIntegrityAfter(rig.ship, Optional.empty(), 1000).entries()) {
            assertEquals(0, entry.cell().y(), "only the keel layer wears: " + entry);
        }
        var ledger = rig.episodeOrRecent().ledger();
        assertEquals(ledger.generated(), ledger.pending() + ledger.reserved() + ledger.consumed()
                + ledger.releasedTotal(), "the ledger balances");
        // Issue #683 (E1): the wear is shown as scrape cues whose tracks run along the slide, +x.
        var scraped = cues.drain().stream()
                .filter(cue -> cue.kind() == dev.voidcraft.model.collision.CollisionCue.Kind.SCRAPE).toList();
        assertTrue(!scraped.isEmpty(), cues.describe());
        scraped.forEach(cue -> assertTrue(cue.pathEnd().orElseThrow().x() > cue.anchor().x(), cue.toString()));
    }

    @Test
    void aBellySlideUnderItsOwnWeightStillWearsTheKeel() {
        // Issue #676 (C9), live finding 2026-12-12: a hull sliding on flat stone presses on it with her weight alone.
        Rig rig = new Rig(scrapes(), 1.5, 20_000);
        rig.crash();
        for (int tick = 0; tick < 4; tick++) {
            rig.tick();
        }
        int intact = rig.state.integrityCount(rig.ship);
        for (int step = 0; step < 40; step++) {
            rig.slide(12 - step * 0.25, 11.75 - step * 0.25, 20_000 * 9.81 * 0.05);
            rig.tick();
        }
        assertTrue(!rig.driver.describe().contains("scrapes=0"), rig.driver.describe() + " " + rig.driver.recent());
        assertTrue(rig.state.integrityCount(rig.ship) > intact, "the keel wore: " + rig.driver.recent());
    }

    @Test
    void capitalArmorWearsLessThanPlateForTheSameSlide() {
        long plate = keelLoss(PLATE);
        long armor = keelLoss(new BlockTypeId("voidcraft", "capital_armor"));
        assertTrue(plate > 0, "the plate keel wore");
        assertTrue(armor < plate, "capital armor's track is shallower: armor " + armor + " plate " + plate);
    }

    /** Integrity points the keel lost over {@link #aBellySlideWearsTheKeelLayerAndNothingAboveIt}'s slide. */
    private static long keelLoss(BlockTypeId keel) {
        Rig rig = new Rig(scrapes(), 1.5, 20_000, keel);
        rig.crash();
        for (int tick = 0; tick < 4; tick++) {
            rig.tick();
        }
        var before = rig.state.snapshotIntegrityAfter(rig.ship, Optional.empty(), 1000).entries();
        long lostBefore = before.stream().mapToLong(e -> e.maximum() - e.remaining()).sum();
        for (int step = 0; step < 20; step++) {
            rig.slide(30 - step, 29 - step, 20_000 * 9.81 * 0.05 * 12);
            rig.tick();
        }
        var after = rig.state.snapshotIntegrityAfter(rig.ship, Optional.empty(), 1000).entries();
        return after.stream().mapToLong(e -> e.maximum() - e.remaining()).sum() - lostBefore;
    }

    @Test
    void aHullRestingWithoutSlipIsNeverScraped() {
        Rig rig = new Rig(scrapes(), 1.5, 20_000);
        rig.crash();
        for (int tick = 0; tick < 4; tick++) {
            rig.tick();
        }
        int intact = rig.state.integrityCount(rig.ship);
        for (int step = 0; step < 200; step++) {
            rig.slide(0, 0, 20_000 * 9.81 * 0.05);
            rig.tick();
        }
        assertTrue(rig.driver.describe().contains("scrapes=0"), rig.driver.describe());
        assertEquals(intact, rig.state.integrityCount(rig.ship));
    }

    private static final BlockTypeId ENGINE = new BlockTypeId("voidcraft", "main_engine");

    private static CollisionConfig shock(int permille) {
        var caps = CollisionConfig.GATES_OFF.caps();
        return new CollisionConfig(EnumSet.of(CollisionGate.SHIP_TERRAIN_DAMAGE, CollisionGate.STRUCTURAL_SHOCK),
                EnumSet.allOf(CollisionDimension.class), new dev.voidcraft.model.collision.CollisionCaps(
                        caps.maxJoulesPerEpisode(), caps.maxCellsPerPatch(), caps.maxPendingEpisodesPerShip(),
                        caps.maxPendingEpisodesServer(), caps.maxImpactSpeed(), permille),
                Optional.of(CALIBRATION));
    }

    /** Issue #679 (D3): a hull with an engine block and its component on the deck above the keel. */
    private static Rig engineRig(CollisionConfig config, BlockCell engine) {
        Rig rig = new Rig(config, 60, 20_000, PLATE, Map.of(engine, ENGINE));
        rig.engineKey = Optional.of(rig.registry.register(rig.ship, PowerTypes.GENERATOR,
                new dev.voidcraft.model.component.ComponentPlacement(engine, new ModelVector(0, 1, 0)),
                new dev.voidcraft.model.component.ComponentHealth(800, 800),
                dev.voidcraft.model.component.ComponentOperatingState.OPERATIONAL,
                Optional.of(new dev.voidcraft.domain.power.PowerLinkExtension(PowerTypes.GENERATOR, 4000, 16, true)),
                dev.voidcraft.model.component.ComponentCause.EXPLICIT_MUTATION, rig.world.tick()).orElseThrow().key());
        return rig;
    }

    @Test
    void aHardLandingShakesTheEngineAboveTheKeelWithoutRemovingABlockOfIt() {
        BlockCell engine = new BlockCell(0, 2, 0);
        Rig rig = engineRig(shock(20), engine);
        rig.crash();
        long pending = rig.episode().ledger().pending();
        rig.tick();
        EpisodeRecord after = rig.episode();
        assertEquals(pending, after.ledger().pending() + after.ledger().consumed() + after.ledger().releasedTotal(),
                "crush plus shock is conserved");
        assertEquals(ENGINE, rig.world.placedBlocks(rig.ship).get(engine), "the shock removes no block");
        int health = rig.engineHealth();
        assertTrue(health < 800, "the engine lost health: " + health + ", " + rig.driver.describe());
        assertTrue(rig.driver.describe().contains("shocks=1"), rig.driver.describe());
        assertTrue(rig.driver.recent().stream().anyMatch(o -> o.toString().contains("shock voidcraft:main_engine")),
                rig.driver.recent().toString());
        // A repeated witness of the same episode adds no second shock: the episode already committed.
        rig.crash();
        rig.tick();
        assertTrue(rig.driver.describe().contains("shocks=1"), rig.driver.describe());
    }

    @Test
    void aZeroShockShareIsTheSameCrashAsTheGateOff() {
        BlockCell engine = new BlockCell(0, 2, 0);
        Rig zero = engineRig(shock(0), engine);
        Rig off = engineRig(config(true, true), engine);
        for (Rig rig : List.of(zero, off)) {
            rig.crash();
            rig.tick();
        }
        assertEquals(off.world.placedBlocks(off.ship), zero.world.placedBlocks(zero.ship));
        assertEquals(off.episode().ledger(), zero.episode().ledger());
        assertEquals(off.engineHealth(), zero.engineHealth());
        assertTrue(zero.driver.describe().contains("shocks=0"), zero.driver.describe());
    }

    @Test
    void drainingPresentationCuesCannotChangeTheBlockMapOrLedger() {
        Rig silent = new Rig(config(true, true), 60, 20_000);
        Rig sounding = new Rig(config(true, true), 60, 20_000);
        var cues = new dev.voidcraft.domain.collision.CollisionCueBook();
        sounding.driver.cues(cues);
        silent.crash();
        sounding.crash();
        int emitted = 0;
        for (int i = 0; i < 12; i++) {
            silent.tick();
            sounding.tick();
            emitted += cues.drain().size();
            assertEquals(silent.world.placedBlocks(silent.ship), sounding.world.placedBlocks(sounding.ship));
            assertEquals(silent.episodeOrRecent().ledger(), sounding.episodeOrRecent().ledger());
        }
        assertTrue(emitted > 0);
    }

    @Test
    void aSecondTickCarriesTheSameEpisodeOnUntilItsWorkIsGone() {
        Rig rig = new Rig(config(true, true), 60, 20_000);
        rig.driver.limitRangeSlice(2);
        rig.crash();
        long budget = rig.episode().ledger().generated();
        long consumed = 0;
        for (int tick = 0; tick < 12; tick++) {
            rig.tick();
            // Simulate the surface index publishing in batches, one tick behind the commit.
            if (tick % 2 == 1) {
                rig.revision = new Revision(1, tick + 2);
            }
            long now = rig.episodeOrRecent().ledger().consumed();
            assertTrue(now >= consumed);
            consumed = now;
        }
        assertEquals(budget, rig.episodeOrRecent().ledger().generated());
        assertTrue(consumed <= budget);
        assertTrue(rig.episodeOrRecent().slices().size() >= 2, rig.driver.describe());
        assertTrue(consumed > 0);
    }

    @Test
    void withoutACalibrationOrTheGateNothingIsReservedOrDamaged() {
        for (CollisionConfig closed : List.of(config(true, false), config(false, true))) {
            Rig rig = new Rig(closed, 60, 20_000);
            rig.crash();
            rig.tick();
            assertEquals(0, rig.episodeOrRecent().slices().size());
            assertEquals(0, rig.state.integrityCount(rig.ship));
            assertEquals(75, rig.world.placedBlocks(rig.ship).size());
        }
    }

    @Test
    void aRaisedDefenseGatesTheCrashOffInsteadOfReachingTheHullThroughIt() {
        Rig rig = new Rig(config(true, true), 60, 20_000);
        rig.defense = Optional.of("shield");
        rig.crash();
        rig.tick();
        assertEquals(0, rig.episodeOrRecent().slices().size());
        assertEquals(75, rig.world.placedBlocks(rig.ship).size());
        assertTrue(rig.driver.describe().contains("shield up"), rig.driver.describe());
        assertTrue(rig.engine.contactDefenseUp(rig.ship).isEmpty(), "the fixture hull carries no shield or field");
    }

    @Test
    void aSoftTouchdownBelowTheYieldPressureCrushesNothing() {
        Rig rig = new Rig(config(true, true), 1.5, 1_000);
        rig.crash();
        rig.tick();
        assertEquals(0, rig.state.integrityCount(rig.ship));
        assertEquals(75, rig.world.placedBlocks(rig.ship).size());
    }

    private static final class Rig implements ContactCrushView, CollisionMaterialPort {
        final List<Double> scrapePressures = new java.util.ArrayList<>();
        final Map<BlockCell, Sample> geology = new LinkedHashMap<>();
        final List<BlockCell> dug = new ArrayList<>();
        final Set<BlockCell> denied = new java.util.HashSet<>();
        final FakeShipWorld world = new FakeShipWorld();
        final ShipKey ship;
        final ShipHandle handle;
        final DamageState state = new DamageState(DamageRuntimeConfig.defaults());
        final DamageEngine engine;
        ContactEpisodeBook book = new ContactEpisodeBook(1, Set.of());
        GroundCrashDriver driver;
        final Map<ContactSliceJournal.Key, ContactSliceJournal.Entry> receipts = new LinkedHashMap<>();
        final CollisionConfig config;
        final double speed;
        final double mass;
        final ComponentRegistry registry;
        Revision revision = new Revision(1, 1);
        long callback = 10;
        Optional<String> defense = Optional.empty();
        Optional<dev.voidcraft.model.component.ComponentKey> engineKey = Optional.empty();

        Rig(CollisionConfig config, double speed, double mass) {
            this(config, speed, mass, PLATE);
        }

        Rig(CollisionConfig config, double speed, double mass, BlockTypeId keel) {
            this(config, speed, mass, keel, Map.of());
        }

        Rig(CollisionConfig config, double speed, double mass, BlockTypeId keel,
                Map<BlockCell, BlockTypeId> overrides) {
            this.config = config;
            this.speed = speed;
            this.mass = mass;
            Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
            for (int x = -2; x <= 2; x++) {
                for (int z = -2; z <= 2; z++) {
                    for (int y = 0; y <= 2; y++) {
                        blocks.put(new BlockCell(x, y, z), y == 0 ? keel : PLATE);
                    }
                }
            }
            blocks.putAll(overrides);
            ship = world.addShip(FRAME, new MassProperties(mass, ModelPoint.ORIGIN), blocks);
            ComponentTypeCatalog types = new ComponentTypeCatalog();
            PowerTypes.registerInto(types);
            registry = new ComponentRegistry(types);
            var topology = new PowerNetworkSystem(registry,
                    new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
            var allocation = new PowerAllocationSystem(registry, topology);
            var shields = new ShieldSystem(registry, Optional.empty(), Optional.of(world.blocks()));
            var power = new ShieldPowerSystem(registry, shields, allocation, topology, ShieldTuning.defaults(),
                    ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
            var protection = new ProtectionPolicy() {
                @Override
                public ProtectionVerdict evaluate(dev.voidcraft.model.damage.DamageHit hit) {
                    return ProtectionVerdict.ALLOW;
                }

                @Override
                public ProtectionVerdict evaluateContact(ShipHandle target, DamageProvenance provenance) {
                    return ProtectionVerdict.ALLOW;
                }
            };
            engine = new DamageEngine(world.directory(), world.state(), world.blocks(), registry, shields, power,
                    ProductionMaterialCatalog.create(), DamageConfig.defaults(DamageTier.S), protection, state,
                    new BoundedInvalidationQueue(8),
                    Optional.of(new BoundedCausalJournal(CausalJournalLimits.patrol())));
            engine.useContactView(this, new MechanicalMaterialCatalog(new ComponentDiscoveryCatalog()));
            world.lifecycle().addLifecycleListener(shields);
            world.lifecycle().addLifecycleListener(power);
            world.lifecycle().addLifecycleListener(engine);
            world.suspend(ship);
            world.reload(ship);
            handle = world.handleOf(ship);
            shields.bindActiveFrames(world.directory(), world.state(), world.tick());
            engine.beginTick(world.tick());
            bindDriver();
        }

        boolean failWrite;

        void bindDriver() {
            var journal = new ContactSliceJournal() {
                @Override
                public void write(Entry entry) {
                    if (failWrite) { throw new IllegalStateException("disk unavailable"); }
                    receipts.put(entry.key(), entry);
                }

                @Override
                public void remove(Key key) { receipts.remove(key); }
            };
            var coordinator = new ContactSliceCoordinator(book, journal, ContactSliceCoordinator.Faults.NONE);
            driver = new GroundCrashDriver(book, coordinator, () -> this.config, new GroundContactColumns(this),
                    new GroundCrashDriver.Damage() {
                        @Override
                        public Optional<ContactCrushPlanner> planner() {
                            return engine.contactPlanner();
                        }

                        @Override
                        public Optional<ContactCrushView> view() {
                            return engine.contactView();
                        }

                        @Override
                        public Optional<Long> frameVersion(ShipHandle target) {
                            return engine.boundFrameVersion(target);
                        }

                        @Override
                        public Optional<String> defenseUp(ShipHandle target) {
                            return defense.isEmpty() ? engine.contactDefenseUp(target.ship()) : defense;
                        }

                        @Override
                        public DamageResult<DamagePlan> admit(ContactDamageRequest request) {
                            if (request.plan().patch().scrape()) {
                                scrapePressures.add(request.plan().patch().pressurePa());
                            }
                            return engine.admitContact(DamageOrigin.SERVER, request);
                        }

                        @Override
                        public DamageResult<DamageCommit> commit(DamagePlan plan) {
                            return engine.commitContact(DamageOrigin.SERVER, plan);
                        }

                        @Override
                        public Optional<dev.voidcraft.model.damage.DamageFault> preflight(DamagePlan plan) {
                            return engine.preflightContact(plan);
                        }

                        @Override
                        public void abandon(DamagePlan plan) {
                            engine.abandonContact(plan);
                        }
                    });
            driver.useTerrain(new dev.voidcraft.domain.collision.TerrainFracture(this,
                    new MechanicalMaterialCatalog(new ComponentDiscoveryCatalog()), (dimension, cell, sample) ->
                            denied.contains(cell) ? Optional.empty()
                                    : Optional.of(() -> !denied.contains(cell) && dug.add(cell))));
        }

        void restart() throws Exception {
            var saved = book.drainDirty().get(0);
            var bytes = dev.voidcraft.model.collision.ContactEpisodeCodec.encode(ship, saved.episodes());
            var loaded = dev.voidcraft.model.collision.ContactEpisodeCodec.decode(ship, bytes);
            assertEquals(saved.episodes(), loaded);
            assertTrue(loaded.get(0).progress().isPresent());
            book = new ContactEpisodeBook(2, Set.of());
            book.rehydrate(loaded, ContactEpisodeBook.CommitProbe.NOTHING_COMMITS, world.tick().tick());
            bindDriver();
        }

        private boolean clearWithinReport;

        void crash() {
            crash(0);
        }

        private boolean hullNormal;
        private double tilt;
        private double shift;
        private int extra;
        private boolean previousEntry;
        private double slope;
        private double offset = .25;

        void crash(double rebound) {
            var frame = tilt == 0 && shift == 0 ? FRAME : new ShipFrame(FRAME.dimension(), ModelPoint.ORIGIN,
                    new WorldPoint(tilt == 0 ? shift : offset, 64, shift),
                    Rotation.ofAxisAngle(0, 0, 1, tilt), 1);
            var entry = new ModelPoint(tilt == 0 ? .5 : 0, 0, .5);
            var normal = hullNormal ? frame.toWorld(new ModelVector(0, 1, 0)) : new WorldVector(0, 1, 0);
            var velocity = new WorldVector(0, -speed, 0);
            var props = new MassProperties(mass, new ModelPoint(.5, 1.5, .5));
            var before = sample(props, velocity, callback);
            var after = sample(props, new WorldVector(0, rebound, 0), callback + 1);
            var body = new CollisionWitness.Body(before, before, after, frame, new BlockCell(0, 0, 0), entry,
                    frame.toModel(normal), velocity,
                    Optional.of(new WorldVector(0, mass * (speed + rebound), 0)));
            var witness = new CollisionWitness(FRAME.dimension(), body,
                    new CollisionWitness.Terrain(new BlockCell(0, 63, 0), 1), frame.toWorld(entry),
                    normal, .5, -velocity.dot(normal), Optional.empty(), CollisionWitness.Confidence.MEASURED,
                    new CollisionWitness.Engine("fake", "test"),
                    CollisionWitness.Provenance.SWEPT_OCCUPIED_CELLS_AND_BODY_RESPONSE, 0);
            var result = new CollisionWitnessTracker.Result(CollisionWitnessTracker.Classification.VALIDATED,
                    CollisionWitnessTracker.Reason.MEASURED, callback + 1, handle, Optional.empty(),
                    Optional.of(witness));
            var results = new java.util.ArrayList<CollisionWitnessTracker.Result>();
            results.add(result);
            if (extra != 0) {
                var at = new ModelPoint(extra + .5, 0, .5);
                var up = new WorldVector(slope, Math.sqrt(1 - slope * slope), 0);
                var start = previousEntry ? sample(props, velocity, callback - 1) : before;
                var second = new CollisionWitness.Body(start, before, after, frame, new BlockCell(extra, 0, 0),
                        at, frame.toModel(up), velocity, body.derivedImpulse());
                var hit = new CollisionWitness(FRAME.dimension(), second,
                        new CollisionWitness.Terrain(new BlockCell(extra, 63, 0), 1), frame.toWorld(at),
                        up, .5, -velocity.dot(up), Optional.empty(), CollisionWitness.Confidence.MEASURED,
                        witness.engine(), witness.provenance(), 0);
                results.add(new CollisionWitnessTracker.Result(CollisionWitnessTracker.Classification.VALIDATED,
                        CollisionWitnessTracker.Reason.MEASURED, callback + 1, handle, Optional.empty(),
                        Optional.of(hit)));
            }
            var poses = new ArrayList<CollisionWitnessTracker.Pose>();
            if (clearWithinReport) {
                for (int i = 2; i <= 4; i++) {
                    poses.add(new CollisionWitnessTracker.Pose(FRAME.dimension(), callback + i, callback + i,
                            handle, FRAME, false, true));
                }
            }
            book.observe(new CollisionWitnessTracker.Report(results, Map.of(), 0, 0, 0, 0, 0, List.of(), 0,
                    0, poses), world.tick().tick(), config, key -> true);
        }

        /** Issue #676 (C9): the hull slides along the ground in +x, pressed down by its own weight. */
        void slide(double slip, double slipAfter, double normalImpulse) {
            slide(slip, slipAfter, normalImpulse, -0.5);
        }

        void slide(double slip, double slipAfter, double normalImpulse, double vertical) {
            callback += 2;
            var entry = new ModelPoint(.5, 0, .5);
            var velocity = new WorldVector(slip, vertical, 0);
            var props = new MassProperties(mass, new ModelPoint(.5, 1.5, .5));
            var before = sample(props, velocity, callback);
            var after = sample(props, new WorldVector(slipAfter, 0, 0), callback + 1);
            var body = new CollisionWitness.Body(before, before, after, FRAME, new BlockCell(0, 0, 0), entry,
                    new ModelVector(0, 1, 0), velocity,
                    Optional.of(new WorldVector(mass * (slipAfter - slip), normalImpulse, 0)));
            var witness = new CollisionWitness(FRAME.dimension(), body,
                    new CollisionWitness.Terrain(new BlockCell(0, 63, 0), 1), FRAME.toWorld(entry),
                    new WorldVector(0, 1, 0), .5, Math.max(.001, -vertical), Optional.empty(),
                    CollisionWitness.Confidence.MEASURED,
                    new CollisionWitness.Engine("fake", "test"),
                    CollisionWitness.Provenance.SWEPT_OCCUPIED_CELLS_AND_BODY_RESPONSE, 0);
            var result = new CollisionWitnessTracker.Result(CollisionWitnessTracker.Classification.VALIDATED,
                    CollisionWitnessTracker.Reason.MEASURED, callback + 1, handle, Optional.empty(),
                    Optional.of(witness));
            book.observe(new CollisionWitnessTracker.Report(List.of(result), Map.of(), 0, 0, 0, 0, 0, List.of(), 0,
                    0, List.of()), world.tick().tick(), config, key -> true);
        }

        private CollisionWitness.Sample sample(MassProperties props, WorldVector velocity, long step) {
            return new CollisionWitness.Sample(new ShipKinematics(handle, FRAME, props, INERTIA, velocity,
                    WorldVector.ZERO, world.tick(), step), ActuatorGeneration.INITIAL, 1, step, step);
        }

        void tick() {
            TickStamp tick = world.tick();
            engine.beginTick(tick);
            driver.resolve(tick);
            driver.commit(tick);
            world.advanceTick();
        }

        int engineHealth() {
            return registry.get(engineKey.orElseThrow()).orElseThrow().health().current();
        }

        EpisodeRecord episode() {
            return book.snapshot().open().get(0);
        }

        EpisodeRecord episodeOrRecent() {
            List<EpisodeRecord> all = new ArrayList<>(book.snapshot().open());
            all.addAll(book.snapshot().recent());
            return all.get(0);
        }

        @Override
        public ShipResult<Revision> revision(ShipHandle target) {
            return ShipResult.of(revision);
        }

        @Override
        public ShipResult<Cell> sample(ShipHandle target, Revision expected, BlockCell cell, TickStamp tick) {
            return world.blocks().sample(world.handleOf(ship), cell).map(block -> {
                Sample material = block.solid() ? new Sample(block.type(), true, 2, 6) : Sample.EMPTY;
                var occupants = registry.inRegion(ship, BlockRegion.of(cell)).orElseThrow().stream()
                        .map(item -> new DamageOccupant(item.key(), cell, item.health())).toList();
                SurfaceCellState surface = !block.solid() ? SurfaceCellState.EMPTY
                        : cell.y() == 0 ? SurfaceCellState.EXTERIOR : SurfaceCellState.INTERIOR;
                return new Cell(surface, material, false, occupants);
            });
        }

        @Override
        public ShipResult<Sample> hullMaterial(ShipHandle target, BlockCell cell) {
            return world.blocks().sample(world.handleOf(ship), cell)
                    .map(block -> block.solid() ? new Sample(block.type(), true, 2, 6) : Sample.EMPTY);
        }

        @Override
        public ShipResult<Sample> terrainMaterial(DimensionKey dimension, BlockCell cell) {
            return ShipResult.of(!dug.contains(cell) && cell.y() <= 63
                    ? geology.getOrDefault(cell, new Sample(STONE, true, 1.5, 6)) : Sample.EMPTY);
        }
    }
}

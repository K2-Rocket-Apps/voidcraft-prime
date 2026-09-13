package dev.voidcraft.replication.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetSolution;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.domain.targeting.TargetSolutionTuning;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #35: what a Science console and a Tactical console are shown, and — more importantly — what
 * they are not.
 */
class ScienceProjectorTest {

    private static final SensorCapability SURVEY =
            new SensorCapability(3200, 70, ScanTier.DEEP, 30, 2, 240);

    private final ScienceProjector projector = new ScienceProjector(ScanThresholds.DEFAULT);

    private static ContactRecord sweptAt(SweepWorld world, ObserverContext observer, int ticks) {
        world.run(10L, ticks);
        return world.ledger.knowledgeOf(observer.id()).orElseThrow()
                .of(SweepWorld.TARGET_SHIP).orElseThrow();
    }

    private static ContactRecord sweptAt(SweepWorld world, StationRole role, int ticks) {
        return sweptAt(world, world.seat(1L, role), ticks);
    }

    @Nested
    @DisplayName("the uncertainty band carries no information the contact did not already carry")
    class Uncertainty {

        @Test
        void theBandIsExactlyTheDisclosedTierAndConfidence() {
            SweepWorld world = SweepWorld.engagement();
            ObserverContext science = world.seat(1L, StationRoles.SCIENCE);
            ContactRecord record = sweptAt(world, science, 400);
            ScanProgressProjection progress =
                    projector.progressOf(record, Optional.of(SURVEY));
            assertEquals(
                    ScanProgressProjection.uncertaintyBandOf(
                            record.tier(), record.confidence(),
                            ScanProgressProjection.DEFAULT_UNCERTAINTY_BANDS),
                    progress.uncertaintyBand(),
                    "the projector must introduce no term of its own");
        }

        /**
         * Two real contacts, swept at ranges an order of magnitude apart, projected through the
         * real projector. This replaced a test that compared one call to
         * {@code uncertaintyBandOf} against an identical second call — a tautology that could not
         * fail, and which was cited as the evidence for the leak argument it was supposed to prove.
         */
        @Test
        void twoContactsAtWildlyDifferentRangesBandIdenticallyWhenTheirKnowledgeMatches() {
            ScanProgressProjection near = projector.progressOf(
                    sweptAt(SweepWorld.engagementAt(100.0), StationRoles.SCIENCE, 400),
                    Optional.of(SURVEY));
            ScanProgressProjection far = projector.progressOf(
                    sweptAt(SweepWorld.engagementAt(800.0), StationRoles.SCIENCE, 400),
                    Optional.of(SURVEY));
            assertEquals(near.tier(), far.tier(), "both contacts reached the same depth");
            assertEquals(near.uncertaintyBand(), far.uncertaintyBand(),
                    "an eightfold difference in range must not move the disclosed band");
        }

        @Test
        void depthNarrowsTheBand() {
            int detection = ScanProgressProjection.uncertaintyBandOf(
                    ScanTier.BASIC, new Confidence(800), 5);
            int analysis = ScanProgressProjection.uncertaintyBandOf(
                    ScanTier.DEEP, new Confidence(800), 5);
            assertTrue(analysis < detection, analysis + " should be tighter than " + detection);
        }

        @Test
        void confidenceNarrowsTheBand() {
            int vague = ScanProgressProjection.uncertaintyBandOf(
                    ScanTier.BETTER, new Confidence(100), 5);
            int sharp = ScanProgressProjection.uncertaintyBandOf(
                    ScanTier.BETTER, new Confidence(1000), 5);
            assertTrue(sharp < vague, sharp + " should be tighter than " + vague);
        }

        @Test
        void everyBandIsInsideItsOwnScale() {
            for (ScanTier tier : ScanTier.values()) {
                for (int permille = 0; permille <= 1000; permille += 50) {
                    int band = ScanProgressProjection.uncertaintyBandOf(
                            tier, new Confidence(permille), 5);
                    assertTrue(band >= 0 && band < 5, tier + "/" + permille + " gave " + band);
                }
            }
        }
    }

    @Nested
    @DisplayName("scan progress is the observer's own clock against their own hardware")
    class Progress {

        @Test
        void aContactAtTheDeepestReachableTierIsNotStillScanning() {
            SweepWorld world = SweepWorld.engagement();
            ObserverContext science = world.seat(1L, StationRoles.SCIENCE);
            ContactRecord record = sweptAt(world, science, 400);
            assertEquals(ScanTier.DEEP, record.tier());
            assertEquals(1000, projector.progressOf(record, Optional.of(SURVEY)).progressPermille());
        }

        @Test
        void aFreshDetectionHasBarelyStarted() {
            SweepWorld world = SweepWorld.engagement();
            ObserverContext science = world.seat(1L, StationRoles.SCIENCE);
            ContactRecord record = sweptAt(world, science, 1);
            assertEquals(ScanTier.BASIC, record.tier());
            assertEquals(0, projector.progressOf(record, Optional.of(SURVEY)).progressPermille());
        }

        @Test
        void aShipWithNoWorkingArraysReportsItCanReachNothing() {
            SweepWorld world = SweepWorld.engagement();
            ObserverContext science = world.seat(1L, StationRoles.SCIENCE);
            ContactRecord record = sweptAt(world, science, 400);
            ScanProgressProjection progress = projector.progressOf(record, Optional.empty());
            assertEquals(ScanTier.NONE, progress.deepestReachable());
        }

        @Test
        void aSearchOnlyShipSaysSoRatherThanLeavingAnOperatorWaiting() {
            SweepWorld world = SweepWorld.engagement();
            ObserverContext science = world.seat(1L, StationRoles.SCIENCE);
            ContactRecord record = sweptAt(world, science, 200);
            SensorCapability search = new SensorCapability(1200, 240, ScanTier.BETTER, 10, 6, 400);
            assertEquals(ScanTier.BETTER,
                    projector.progressOf(record, Optional.of(search)).deepestReachable());
        }

        @Test
        void everyProjectableContactGetsAProgressLine() {
            SweepWorld world = SweepWorld.engagement();
            ObserverContext science = world.seat(1L, StationRoles.SCIENCE);
            world.run(10L, 400);
            assertEquals(1, projector.progress(
                    world.ledger.knowledgeOf(science.id()).orElseThrow(),
                    Optional.of(SURVEY)).size());
        }
    }

    @Nested
    @DisplayName("a Tactical solution summary drops everything that names the target")
    class Solution {

        @Test
        void theSummaryKeepsTheOpaqueHandleAndTheQualityAndNothingIdentifying() {
            SweepWorld world = SweepWorld.engagement();
            ObserverContext tactical = world.seat(1L, StationRoles.TACTICAL);
            ContactRecord record = sweptAt(world, tactical, 400);
            TargetSolutionService service = new TargetSolutionService(
                    world.ledger, world.discovered, TargetSolutionTuning.DEFAULT);
            TargetSolution solution = service.solve(tactical,
                            TargetDesignation.ofHull(record.token(), new TickStamp(410L)),
                            new TickStamp(410L))
                    .solution()
                    .orElseThrow();

            TargetSolutionProjection projection = projector.solution(
                    solution, TargetSolutionTuning.DEFAULT.analysisFreshTicks());
            assertEquals(record.token(), projection.contact());
            assertEquals(solution.tier(), projection.tier());
            assertEquals(solution.quality().partsPerThousand(), projection.qualityPermille());
            assertTrue(projection.subsystemIndex().isEmpty());
            assertNotEquals(solution.target().value(), projection.contact().value(),
                    "the wire handle must not be the target's own identity");
        }

        @Test
        void aDesignatedSubsystemKeepsItsIndexAndClassButNotItsComponent() {
            SweepWorld world = SweepWorld.engagement();
            ObserverContext tactical = world.seat(1L, StationRoles.TACTICAL);
            ContactRecord record = sweptAt(world, tactical, 400);
            TargetSolutionService service = new TargetSolutionService(
                    world.ledger, world.discovered, TargetSolutionTuning.DEFAULT);
            int index = world.discovered
                    .discoveryOf(tactical.id(), SweepWorld.TARGET_SHIP)
                    .orElseThrow()
                    .subsystems()
                    .stream()
                    .filter(identity -> identity.subsystemClass()
                            == dev.voidcraft.model.sensor.SubsystemClass.WEAPON)
                    .findFirst()
                    .orElseThrow()
                    .index();
            TargetSolution solution = service.solve(tactical,
                            TargetDesignation.ofSubsystem(record.token(), index, new TickStamp(410L)),
                            new TickStamp(410L))
                    .solution()
                    .orElseThrow();

            TargetSolutionProjection projection = projector.solution(
                    solution, TargetSolutionTuning.DEFAULT.analysisFreshTicks());
            assertEquals(index, projection.subsystemIndex().orElseThrow());
            assertEquals(dev.voidcraft.model.sensor.SubsystemClass.WEAPON,
                    projection.subsystemClass().orElseThrow());
        }
    }
}

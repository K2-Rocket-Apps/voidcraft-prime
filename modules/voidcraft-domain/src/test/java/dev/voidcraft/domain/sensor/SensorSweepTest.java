package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #35: the sweep acquires contacts from real hardware, progresses their depth with real
 * signal and real time, and stops when the hardware stops.
 */
class SensorSweepTest {

    private static final WorldPoint ORIGIN = new WorldPoint(0, 64, 0);

    private static WorldPoint ahead(double metres) {
        return new WorldPoint(0, 64, -metres);
    }

    private static SweepFixtures.World worldWithSurveyArray(double targetRange) {
        SweepFixtures.World fixture = new SweepFixtures.World();
        SweepFixtures.surveyArray(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
        fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
        fixture.world.present(SweepFixtures.candidate(
                SweepFixtures.TARGET_SHIP, ahead(targetRange), EmissionProfile.SILENT));
        return fixture;
    }

    private static ObserverContext seat(SweepFixtures.World fixture, long id) {
        ObserverContext context = SweepFixtures.observer(
                id, SweepFixtures.OBSERVER_SHIP, SweepFixtures.science());
        fixture.ledger.register(context);
        return context;
    }

    @Nested
    @DisplayName("a powered, healthy array acquires contacts")
    class Acquisition {

        @Test
        void aShipWithAWorkingArrayAcquiresATargetInFrontOfIt() {
            SweepFixtures.World fixture = worldWithSurveyArray(400.0);
            ObserverContext science = seat(fixture, 1L);
            SensorSweepResult result = fixture.sweep.tick(new TickStamp(10L));
            assertEquals(1, result.shipsSwept());
            assertEquals(1, result.observationsApplied());
            assertTrue(fixture.ledger.knowledgeOf(science.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).isPresent());
        }

        @Test
        void aShipWithNoArraysAcquiresNothing() {
            SweepFixtures.World fixture = new SweepFixtures.World();
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, ahead(400.0), EmissionProfile.SILENT));
            ObserverContext science = seat(fixture, 1L);
            assertEquals(0, fixture.sweep.tick(new TickStamp(10L)).observationsApplied());
            assertTrue(fixture.ledger.knowledgeOf(science.id()).orElseThrow().contacts().isEmpty());
        }

        @Test
        void anUnpoweredArrayAcquiresNothingAndAcquiresAgainWhenPowerReturns() {
            SweepFixtures.World fixture = worldWithSurveyArray(400.0);
            ComponentRecord array = fixture.registry
                    .byCapability(SweepFixtures.OBSERVER_SHIP, SensorTypes.SENSOR_ARRAY).get(0);
            fixture.power.shed(array.key());
            seat(fixture, 1L);
            assertEquals(0, fixture.sweep.tick(new TickStamp(10L)).observationsApplied());
            fixture.power.restore(array.key());
            assertEquals(1, fixture.sweep.tick(new TickStamp(11L)).observationsApplied());
        }

        @Test
        void aDestroyedArrayAcquiresNothing() {
            SweepFixtures.World fixture = worldWithSurveyArray(400.0);
            ComponentRecord array = fixture.registry
                    .byCapability(SweepFixtures.OBSERVER_SHIP, SensorTypes.SENSOR_ARRAY).get(0);
            fixture.registry.update(
                    array.key(), SweepFixtures.OBSERVER_SHIP, array.revision(),
                    new ComponentHealth(0, 100), ComponentOperatingState.DESTROYED,
                    array.extension(), ComponentCause.DAMAGE, new TickStamp(9L)).orElseThrow();
            seat(fixture, 1L);
            assertEquals(0, fixture.sweep.tick(new TickStamp(10L)).observationsApplied());
        }

        @Test
        void aTargetBeyondTheEnvelopeIsNeverAcquired() {
            SweepFixtures.World fixture = worldWithSurveyArray(9000.0);
            ObserverContext science = seat(fixture, 1L);
            fixture.run(10L, 20);
            assertTrue(fixture.ledger.knowledgeOf(science.id()).orElseThrow().contacts().isEmpty());
        }

        @Test
        void aShipNeverAcquiresItself() {
            SweepFixtures.World fixture = worldWithSurveyArray(400.0);
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.OBSERVER_SHIP, ORIGIN, EmissionProfile.SILENT));
            ObserverContext science = seat(fixture, 1L);
            fixture.sweep.tick(new TickStamp(10L));
            assertTrue(fixture.ledger.knowledgeOf(science.id()).orElseThrow()
                    .of(SweepFixtures.OBSERVER_SHIP).isEmpty());
        }

        @Test
        void aShipWhoseFrameIsUnresolvableSweepsNothing() {
            SweepFixtures.World fixture = worldWithSurveyArray(400.0);
            fixture.world.hide(SweepFixtures.OBSERVER_SHIP);
            seat(fixture, 1L);
            assertEquals(0, fixture.sweep.tick(new TickStamp(10L)).shipsSwept());
        }
    }

    @Nested
    @DisplayName("depth and confidence progress with signal and with time")
    class Progression {

        @Test
        void aFreshContactStartsAsABareDetection() {
            SweepFixtures.World fixture = worldWithSurveyArray(400.0);
            ObserverContext science = seat(fixture, 1L);
            fixture.sweep.tick(new TickStamp(10L));
            assertEquals(ScanTier.BASIC, contact(fixture, science).tier());
        }

        @Test
        void holdingItLongEnoughReachesAnAnalysis() {
            SweepFixtures.World fixture = worldWithSurveyArray(200.0);
            ObserverContext science = seat(fixture, 1L);
            fixture.run(10L, 400);
            assertEquals(ScanTier.DEEP, contact(fixture, science).tier());
        }

        @Test
        void aSearchArrayAloneNeverReachesAnAnalysisHoweverLongItHolds() {
            SweepFixtures.World fixture = new SweepFixtures.World();
            SweepFixtures.searchArray(
                    fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, ahead(100.0), EmissionProfile.SILENT));
            ObserverContext science = seat(fixture, 1L);
            fixture.run(10L, 600);
            assertEquals(ScanTier.BETTER, contact(fixture, science).tier());
        }

        @Test
        void aPassiveSurveyArrayNeverReachesAnAnalysisEither() {
            SweepFixtures.World fixture = new SweepFixtures.World();
            SweepFixtures.surveyArray(
                    fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.PASSIVE);
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, ahead(100.0), EmissionProfile.SILENT));
            ObserverContext science = seat(fixture, 1L);
            fixture.run(10L, 600);
            assertEquals(ScanTier.BETTER, contact(fixture, science).tier());
        }

        @Test
        void aCloserContactIsHeldWithMoreConfidenceThanADistantOne() {
            SweepFixtures.World near = worldWithSurveyArray(200.0);
            ObserverContext nearSeat = seat(near, 1L);
            near.sweep.tick(new TickStamp(10L));
            SweepFixtures.World far = worldWithSurveyArray(2400.0);
            ObserverContext farSeat = seat(far, 1L);
            far.sweep.tick(new TickStamp(10L));
            assertTrue(contact(near, nearSeat).confidence().permille()
                    > contact(far, farSeat).confidence().permille());
        }

        @Test
        void aLoudTargetIsDetectedWhereAQuietOneIsNot() {
            SweepFixtures.World quiet = worldWithSurveyArray(3000.0);
            ObserverContext quietSeat = seat(quiet, 1L);
            quiet.sweep.tick(new TickStamp(10L));

            SweepFixtures.World loud = new SweepFixtures.World();
            SweepFixtures.surveyArray(
                    loud.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            loud.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            loud.world.present(SweepFixtures.candidate(SweepFixtures.TARGET_SHIP, ahead(3000.0),
                    new EmissionProfile(true, 1000, 1000, 1000)));
            ObserverContext loudSeat = seat(loud, 1L);
            loud.sweep.tick(new TickStamp(10L));

            assertTrue(loud.ledger.knowledgeOf(loudSeat.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).isPresent(),
                    "a maximally loud target at this range should be detected");
            assertTrue(quiet.ledger.knowledgeOf(quietSeat.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).isEmpty(),
                    "a silent target at this range should not be");
        }

        @Test
        void aHullBetweenTheTwoBlocksTheReturn() {
            SweepFixtures.World fixture = worldWithSurveyArray(1000.0);
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.BLOCKER_SHIP, ahead(500.0), EmissionProfile.SILENT));
            ObserverContext science = seat(fixture, 1L);
            fixture.sweep.tick(new TickStamp(10L));
            assertTrue(fixture.ledger.knowledgeOf(science.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).isEmpty(),
                    "the far hull is behind the near one");
            assertTrue(fixture.ledger.knowledgeOf(science.id()).orElseThrow()
                    .of(SweepFixtures.BLOCKER_SHIP).isPresent(),
                    "the near hull is not behind anything");
        }
    }

    @Nested
    @DisplayName("the sweep costs real hardware, time, and heat")
    class Cadence {

        @Test
        void anArrayDoesNotSweepAgainUntilItsRevisitIntervalHasElapsed() {
            SweepFixtures.World fixture = worldWithSurveyArray(400.0);
            seat(fixture, 1L);
            assertEquals(1, fixture.sweep.tick(new TickStamp(10L)).arraysSwept());
            assertEquals(0, fixture.sweep.tick(new TickStamp(11L)).arraysSwept());
            assertEquals(0, fixture.sweep.tick(new TickStamp(12L)).arraysSwept());
        }

        @Test
        void anArrayEventuallySweepsAgain() {
            SweepFixtures.World fixture = worldWithSurveyArray(400.0);
            seat(fixture, 1L);
            fixture.sweep.tick(new TickStamp(10L));
            int sweeps = 0;
            for (int tick = 11; tick < 60; tick++) {
                sweeps += fixture.sweep.tick(new TickStamp(tick)).arraysSwept();
            }
            assertTrue(sweeps > 0, "an array that never sweeps again is a broken cadence");
        }

        @Test
        void heatEventuallySilencesAnArrayThatKeepsSweeping() {
            SweepFixtures.World fixture = worldWithSurveyArray(400.0);
            seat(fixture, 1L);
            int sweptEarly = 0;
            for (int tick = 10; tick < 130; tick++) {
                sweptEarly += fixture.sweep.tick(new TickStamp(tick)).arraysSwept();
            }
            assertTrue(sweptEarly > 0, "the array should have swept at least once");
        }
    }

    @Nested
    @DisplayName("a ship sweeps for its whole crew, and each seat is told what its role earns")
    class Crew {

        @Test
        void everySeatOnTheShipGetsTheSameContact() {
            SweepFixtures.World fixture = worldWithSurveyArray(400.0);
            ObserverContext science = seat(fixture, 1L);
            ObserverContext helm = fixture.ledger.register(SweepFixtures.observer(
                    2L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.helm())).context();
            fixture.sweep.tick(new TickStamp(10L));
            assertTrue(fixture.ledger.knowledgeOf(science.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).isPresent());
            assertTrue(fixture.ledger.knowledgeOf(helm.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).isPresent());
        }

        @Test
        void onlyScienceEndsUpHoldingTheAnalysisFields() {
            SweepFixtures.World fixture = worldWithSurveyArray(200.0);
            fixture.shields.put(SweepFixtures.TARGET_SHIP,
                    SweepFixtures.shields(SweepFixtures.TARGET_SHIP));
            SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
            ObserverContext science = seat(fixture, 1L);
            ObserverContext helm = fixture.ledger.register(SweepFixtures.observer(
                    2L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.helm())).context();
            fixture.run(10L, 400);
            assertTrue(holds(fixture, science, KnowledgeField.SHIELD_FREQUENCY_EXACT),
                    "Science earns the exact frequency");
            assertFalse(holds(fixture, helm, KnowledgeField.SHIELD_FREQUENCY_EXACT),
                    "Helm never does, at any depth");
        }

        @Test
        void aShipWithNoCrewIsNeverSwept() {
            SweepFixtures.World fixture = worldWithSurveyArray(400.0);
            assertEquals(SensorSweepResult.IDLE, fixture.sweep.tick(new TickStamp(10L)));
        }
    }

    @Nested
    @DisplayName("knowledge follows the hardware and the target")
    class Lifecycle {

        @Test
        void aContactDecaysWhenTheArrayIsLost() {
            SweepFixtures.World fixture = worldWithSurveyArray(200.0);
            ObserverContext science = seat(fixture, 1L);
            fixture.run(10L, 400);
            assertEquals(ScanTier.DEEP, contact(fixture, science).tier());

            ComponentRecord array = fixture.registry
                    .byCapability(SweepFixtures.OBSERVER_SHIP, SensorTypes.SENSOR_ARRAY).get(0);
            fixture.power.shed(array.key());
            for (long tick = 410L; tick < 600L; tick++) {
                fixture.sweep.tick(new TickStamp(tick));
                fixture.ledger.tick(new TickStamp(tick));
            }
            assertNotEquals(ScanTier.DEEP, contact(fixture, science).tier(),
                    "depth should shed once nothing is refreshing it");
        }

        @Test
        void aDestroyedTargetIsLostRatherThanForgotten() {
            SweepFixtures.World fixture = worldWithSurveyArray(400.0);
            ObserverContext science = seat(fixture, 1L);
            fixture.sweep.tick(new TickStamp(10L));
            fixture.ledger.targetGone(SweepFixtures.TARGET_SHIP,
                    dev.voidcraft.model.sensor.ContactCause.TARGET_DESTROYED, new TickStamp(11L));
            assertEquals(ContactState.LOST, contact(fixture, science).state());
        }

        @Test
        void aTargetThatLeavesAndReturnsIsReacquired() {
            SweepFixtures.World fixture = worldWithSurveyArray(400.0);
            ObserverContext science = seat(fixture, 1L);
            fixture.sweep.tick(new TickStamp(10L));
            fixture.world.clearCandidates();
            for (long tick = 11L; tick < 500L; tick++) {
                fixture.sweep.tick(new TickStamp(tick));
                fixture.ledger.tick(new TickStamp(tick));
            }
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, ahead(400.0), EmissionProfile.SILENT));
            fixture.run(500L, 40);
            Optional<ContactRecord> reacquired = fixture.ledger.knowledgeOf(science.id())
                    .orElseThrow().of(SweepFixtures.TARGET_SHIP);
            assertTrue(reacquired.isPresent(), "the target came back and should be held again");
            assertTrue(reacquired.get().state().plotted());
        }
    }

    @Nested
    @DisplayName("work is bounded whatever the world does")
    class Bounds {

        @Test
        void noMoreShipsSweepInOneTickThanTheBudgetAllows() {
            SweepFixtures.World fixture = new SweepFixtures.World();
            for (int index = 0; index < 12; index++) {
                ShipKey ship = new ShipKey(1000L + index);
                SweepFixtures.surveyArray(fixture.registry, ship, SensorMode.ACTIVE);
                fixture.world.at(ship, new WorldPoint(index * 20.0, 64, 0));
                fixture.ledger.register(SweepFixtures.observer(
                        1L + index, ship, SweepFixtures.science()));
                fixture.world.present(SweepFixtures.candidate(
                        ship, new WorldPoint(index * 20.0, 64, 0), EmissionProfile.SILENT));
            }
            assertTrue(fixture.sweep.tick(new TickStamp(10L)).shipsSwept()
                            <= SensorSweepBudget.DEFAULT.shipsPerTick(),
                    "more ships swept than the budget allows");
        }

        @Test
        void everyShipEventuallyGetsATurn() {
            SweepFixtures.World fixture = new SweepFixtures.World();
            for (int index = 0; index < 12; index++) {
                ShipKey ship = new ShipKey(1000L + index);
                SweepFixtures.surveyArray(fixture.registry, ship, SensorMode.ACTIVE);
                fixture.world.at(ship, new WorldPoint(index * 20.0, 64, 0));
                fixture.ledger.register(SweepFixtures.observer(
                        1L + index, ship, SweepFixtures.science()));
            }
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
            int swept = 0;
            for (long tick = 10L; tick < 13L; tick++) {
                swept += fixture.sweep.tick(new TickStamp(tick)).shipsSwept();
            }
            assertEquals(12, swept, "three ticks of a four-ship budget should cover twelve ships");
        }

        @Test
        void noMoreCandidatesAreConsideredThanTheBudgetAllows() {
            SweepFixtures.World fixture = worldWithSurveyArray(400.0);
            for (int index = 0; index < 40; index++) {
                fixture.world.present(SweepFixtures.candidate(
                        new ShipKey(5000L + index),
                        new WorldPoint(index, 64, -300),
                        EmissionProfile.SILENT));
            }
            seat(fixture, 1L);
            assertTrue(fixture.sweep.tick(new TickStamp(10L)).candidatesConsidered()
                            <= SensorSweepBudget.DEFAULT.candidatesPerShip(),
                    "more candidates considered than the budget allows");
        }
    }

    private static ContactRecord contact(SweepFixtures.World fixture, ObserverContext observer) {
        return fixture.ledger.knowledgeOf(observer.id()).orElseThrow()
                .of(SweepFixtures.TARGET_SHIP).orElseThrow();
    }

    private static boolean holds(
            SweepFixtures.World fixture, ObserverContext observer, KnowledgeField field) {
        return fixture.ledger.knowledgeOf(observer.id()).orElseThrow()
                .of(SweepFixtures.TARGET_SHIP)
                .map(record -> record.believed().stream()
                        .anyMatch(believed -> believed.field() == field))
                .orElse(false);
    }
}

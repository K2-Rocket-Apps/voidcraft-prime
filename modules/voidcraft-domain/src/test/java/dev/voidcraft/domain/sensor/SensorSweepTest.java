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
import dev.voidcraft.model.sensor.SensorArrayTuning;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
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

        @Test
        void anArrayPaysNoHeatForASweepThatCouldNotRun() {
            SweepFixtures.World blind = worldWithSurveyArray(400.0);
            blind.world.hide(SweepFixtures.OBSERVER_SHIP);
            seat(blind, 1L);
            blind.sweep.tick(new TickStamp(10L));
            // The frame comes back, and the array must be ready this tick rather than serving out
            // a revisit interval it never earned.
            blind.world.reveal(SweepFixtures.OBSERVER_SHIP);
            assertEquals(1, blind.sweep.tick(new TickStamp(11L)).arraysSwept(),
                    "an array held off by an unresolvable frame must not have paid its cadence");
        }
    }

    @Nested
    @DisplayName("depth and confidence progress with signal and with time")
    class Progression {

        /**
         * The believed position must actually be believed. The sweep computes an uncertainty from
         * range and tier; before this was covered it computed it, carried it, and never spent it,
         * so a marginal contact three kilometres away plotted to the centimetre exactly like one
         * alongside — truth wearing the word "estimate".
         */
        @Test
        void theBelievedPositionIsDegradedByItsOwnUncertainty() {
            SweepFixtures.World fixture = worldWithSurveyArray(2400.0);
            ObserverContext seat = seat(fixture, 1L);
            fixture.sweep.tick(new TickStamp(10L));
            ContactRecord record = contact(fixture, seat);
            assertTrue(record.estimate().positionSigmaMetres() > 1.0);
            assertNotEquals(ahead(2400.0), record.estimate().position(),
                    "the believed position must not be the target's exact anchor");
            assertTrue(record.estimate().position().distanceTo(ahead(2400.0))
                            <= record.estimate().positionSigmaMetres() * 2.0,
                    "and it must still be inside the uncertainty it reports");
        }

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

        /**
         * This asserted the opposite until a review found it: a contact's disclosed confidence used
         * to be the raw signal, which an observer can invert to a metre-accurate range and to the
         * target's shields-up, reactor and speed state. Two contacts at the same tier must be
         * indistinguishable by it.
         */
        @Test
        void confidenceDoesNotBetrayHowFarAwayAContactIs() {
            SweepFixtures.World near = worldWithSurveyArray(200.0);
            ObserverContext nearSeat = seat(near, 1L);
            near.sweep.tick(new TickStamp(10L));
            SweepFixtures.World far = worldWithSurveyArray(2400.0);
            ObserverContext farSeat = seat(far, 1L);
            far.sweep.tick(new TickStamp(10L));
            assertEquals(contact(near, nearSeat).tier(), contact(far, farSeat).tier());
            assertEquals(contact(near, nearSeat).confidence(), contact(far, farSeat).confidence());
        }

        @Test
        void confidenceDoesNotBetrayWhatTheTargetIsDoingEither() {
            SweepFixtures.World quiet = worldWithSurveyArray(600.0);
            ObserverContext quietSeat = seat(quiet, 1L);
            quiet.sweep.tick(new TickStamp(10L));

            SweepFixtures.World loud = new SweepFixtures.World();
            SweepFixtures.surveyArray(
                    loud.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            loud.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            loud.world.present(SweepFixtures.candidate(SweepFixtures.TARGET_SHIP, ahead(600.0),
                    new EmissionProfile(true, 1000, 1000, 1000)));
            ObserverContext loudSeat = seat(loud, 1L);
            loud.sweep.tick(new TickStamp(10L));

            assertEquals(contact(quiet, quietSeat).confidence(), contact(loud, loudSeat).confidence(),
                    "raised shields and a spun-up reactor are classification-tier facts");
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

        /**
         * This test used to assert the opposite of its own name — that the array <em>did</em> sweep
         * — which cannot fail and left the heat ceiling with no coverage at all. An array driven
         * harder than its own cooling rate must go silent and must come back once it has cooled.
         */
        @Test
        void heatSilencesAnArrayDrivenHarderThanItCanCoolAndItRecovers() {
            SweepFixtures.World fixture = new SweepFixtures.World();
            fixture.surveyTuning = SweepFixtures.RUNAWAY_TUNING;
            SweepFixtures.surveyArray(
                    fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, ahead(200.0), EmissionProfile.SILENT));
            seat(fixture, 1L);

            int swept = 0;
            for (int tick = 10; tick < 60; tick++) {
                swept += fixture.sweep.tick(new TickStamp(tick)).arraysSwept();
            }
            assertTrue(swept > 0, "the array should have swept before it saturated");

            int lateSweeps = 0;
            for (int tick = 60; tick < 150; tick++) {
                lateSweeps += fixture.sweep.tick(new TickStamp(tick)).arraysSwept();
            }
            assertEquals(0, lateSweeps, "a saturated array must stop returning anything");

            int recovered = 0;
            for (int tick = 150; tick < 900; tick++) {
                recovered += fixture.sweep.tick(new TickStamp(tick)).arraysSwept();
            }
            assertTrue(recovered > 0, "and must come back once it has cooled");
        }

        /**
         * The shipped tuning is the other half of the same invariant: every mode of every array
         * type must shed at least as much heat between its own sweeps as one sweep makes, or it
         * diverges and switches itself off for good.
         */
        @Test
        void everyShippedModeIsSustainableAtItsOwnCadence() {
            for (SensorArrayTuning tuning
                    : List.of(SensorTypes.SEARCH_TUNING, SensorTypes.SURVEY_TUNING)) {
                for (SensorMode mode : SensorMode.values()) {
                    int heat = (int) ((long) tuning.heatPerSweep() * mode.heatPermille() / 1000L);
                    int revisit = Math.max(1,
                            (int) ((long) tuning.baseRevisitIntervalTicks()
                                    * mode.revisitPermille() / 1000L));
                    int shed = tuning.coolingPerTick() * (revisit - 1);
                    assertTrue(shed >= heat,
                            mode + " makes " + heat + " heat per sweep and sheds only " + shed
                                    + " between sweeps, so it diverges");
                }
            }
        }

        /**
         * The defect this covers: every array used to be handed the suite's fastest revisit
         * interval, so fitting a quick search array beside a slow survey array drove the survey
         * array at three times its tuned rate until it cooked itself. Owning both instruments was
         * strictly worse than owning one, which inverts the point of having two types.
         */
        @Test
        void aSlowArrayKeepsItsOwnCadenceWhenAFastOneIsFittedBesideIt() {
            SweepFixtures.World both = new SweepFixtures.World();
            SweepFixtures.surveyArray(both.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            SweepFixtures.searchArray(both.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            both.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            both.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, ahead(200.0), EmissionProfile.SILENT));
            ObserverContext seat = seat(both, 1L);
            both.run(10L, 400);

            assertEquals(ScanTier.DEEP, contact(both, seat).tier(),
                    "a ship carrying both instruments must still be able to analyse");
        }

        /**
         * And the mode that exists for fast analysis must be able to produce one. An earlier tuning
         * made {@code FOCUSED} diverge, so the only mode on the only array that can reach an
         * analysis could never actually reach it at any range.
         */
        @Test
        void aFocusedSurveyArrayCanReachAnAnalysis() {
            SweepFixtures.World fixture = new SweepFixtures.World();
            SweepFixtures.surveyArray(
                    fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.FOCUSED);
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, ahead(400.0), EmissionProfile.SILENT));
            ObserverContext seat = seat(fixture, 1L);
            fixture.run(10L, 400);
            assertEquals(ScanTier.DEEP, contact(fixture, seat).tier());
        }

        /**
         * The live array runtime is a server-side store keyed by a component a player can destroy
         * and rebuild. It must shrink again when they do.
         */
        @Test
        void theLiveArrayStateOfADestroyedArrayIsForgotten() {
            SweepFixtures.World fixture = worldWithSurveyArray(400.0);
            seat(fixture, 1L);
            fixture.sweep.tick(new TickStamp(10L));
            assertEquals(1, fixture.sweep.runtime().size());

            ComponentRecord array = fixture.registry
                    .byCapability(SweepFixtures.OBSERVER_SHIP, SensorTypes.SENSOR_ARRAY).get(0);
            fixture.registry.remove(array.key(), SweepFixtures.OBSERVER_SHIP, array.revision(),
                    ComponentCause.DAMAGE, new TickStamp(11L)).orElseThrow();
            SweepFixtures.surveyArray(
                    fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            fixture.sweep.tick(new TickStamp(12L));
            assertEquals(1, fixture.sweep.runtime().size(),
                    "destroying and rebuilding a dish must not leave a dead entry behind");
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

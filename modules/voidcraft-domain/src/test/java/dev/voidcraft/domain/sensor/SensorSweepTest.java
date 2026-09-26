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
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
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
        void aShipWhoseModelSpaceIsAFarShipyardStillAcquiresATargetInFrontOfIt() {
            // Issue #171's live run: on Valkyrien Skies a hull's model space is its shipyard, tens of
            // millions of metres from where the hull flies, so the model origin converted to world
            // space lies nowhere near the ship. Searching for candidates around that point found
            // no ship at all on a live server, while every fixture, whose model origin sits beside
            // the hull, passed.
            SweepFixtures.World fixture = new SweepFixtures.World();
            BlockCell shipyard = new BlockCell(-28_669_960, 144, 12_290_044);
            SweepFixtures.install(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorTypes.SURVEY_ARRAY,
                    shipyard, new ModelVector(0, 0, -1), new ComponentHealth(100, 100),
                    Optional.of(new SensorExtension(SensorTypes.SURVEY_ARRAY, SensorMode.ACTIVE)));
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN, shipyard.centreInModel());
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, ahead(400.0), EmissionProfile.SILENT));
            ObserverContext science = seat(fixture, 1L);

            SensorSweepResult result = fixture.sweep.tick(new TickStamp(10L));

            assertEquals(1, result.observationsApplied(), "the target 400 m ahead is in range of the hull");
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
            // One axis from vacuous, and worth knowing: the target is at x = 0, which is a grid
            // line, so x reduces to itself. Under Issue #174's flooring quantiser a belief could
            // never coincide with the truth on an axis it was off the grid on; under a
            // nearest-quantum one it can, and if this fixture ever put y and z on grid lines too
            // the assertion would hold vacuously. y and z are not, and ReductionBias asserts the
            // reduction's actual properties rather than inferring them from an inequality.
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

        @Test
        void aHullBetweenTheTwoBlocksTheReturnWhenTheObserversModelSpaceIsAFarShipyard() {
            // Occlusion measures its line of sight from the observer's hull as well (Issue #171): from
            // the shipyard's model origin, mapped to world space, the line to the far hull would pass
            // nowhere near the near one.
            SweepFixtures.World fixture = new SweepFixtures.World();
            BlockCell shipyard = new BlockCell(-28_669_960, 144, 12_290_044);
            SweepFixtures.install(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorTypes.SURVEY_ARRAY,
                    shipyard, new ModelVector(0, 0, -1), new ComponentHealth(100, 100),
                    Optional.of(new SensorExtension(SensorTypes.SURVEY_ARRAY, SensorMode.ACTIVE)));
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN, shipyard.centreInModel());
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, ahead(1000.0), EmissionProfile.SILENT));
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.BLOCKER_SHIP, ahead(500.0), EmissionProfile.SILENT));
            ObserverContext science = seat(fixture, 1L);

            fixture.sweep.tick(new TickStamp(10L));

            assertTrue(fixture.ledger.knowledgeOf(science.id()).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).isEmpty(), "the far hull is behind the near one");
            assertTrue(fixture.ledger.knowledgeOf(science.id()).orElseThrow()
                    .of(SweepFixtures.BLOCKER_SHIP).isPresent(), "the near hull is not behind anything");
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

    /**
     * Issue #174: the reduction that turns truth into belief must be an uncertainty rather than a
     * translation.
     *
     * <p>The quantiser floored, so every coordinate moved down and none moved up. That is a
     * displacement in a fixed world direction — negative on x, y and z at once — rather than an
     * error of unknown sign, and it is not something an observer can be said to be uncertain
     * about: two observers on opposite sides of a hull agreed on which way their belief was wrong,
     * and a guided round steered by one of them led systematically short. Issue #31's cascade
     * measured it costing a warhead a cell.
     *
     * <p>Six of these eight cases fail against {@code Math.floor} and pass against a
     * nearest-quantum reduction; the other two guard what the change may <em>not</em> alter, so
     * they pass against either and say so in their own javadoc. A case that cannot fail against
     * the defect it is named for is not a regression test, and counting them honestly is the
     * difference between eight tests and six. None of them reaches for a tolerance where an exact
     * answer exists.
     */
    @Nested
    @DisplayName("a believed position is displaced, not translated")
    class ReductionBias {

        /** Enough positions to spread the truth right across the quantum grid on all three axes. */
        private static final int SAMPLES = 120;

        /**
         * The observer sits at the world origin and looks down negative Z, which is where the
         * shipped survey array looks. The origin is deliberate: it is the point the old flooring
         * bias pointed away from, so an axis that crosses it exercises both sides of the grid.
         */
        private static final WorldPoint OBSERVER_ANCHOR = new WorldPoint(0, 0, 0);

        private static final BlockCell FORWARD_ARRAY_CELL = new BlockCell(0, 0, 4);
        private static final ModelVector FORWARD_FACING = new ModelVector(0, 0, -1);

        /**
         * The mirror of {@link #FORWARD_ARRAY_CELL} through the ship origin. An array occupies the
         * <em>centre</em> of its cell, so the cell that mirrors {@code (0, 0, 4)} is
         * {@code (-1, -1, -5)} and not {@code (0, 0, -4)}: centre {@code (0.5, 0.5, 4.5)} negates
         * to {@code (-0.5, -0.5, -4.5)}, which is the centre of {@code (-1, -1, -5)}. Getting this
         * wrong would leave the mirrored array half a metre off its reflection, the two ranges
         * would differ, and the quanta with them — the case would then be asserting arithmetic
         * noise rather than the symmetry it is named for.
         */
        private static final BlockCell MIRRORED_ARRAY_CELL = new BlockCell(-1, -1, -5);
        private static final ModelVector MIRRORED_FACING = new ModelVector(0, 0, 1);

        /** Samples in the constant-quantum walk, and how far off the boresight it stands. */
        private static final int WALK_SAMPLES = 200;

        private static final double WALK_STANDOFF_METRES = 500.0;

        /**
         * Where the observing hull sits at each step of the walk, in a straight line whose three
         * components advance at rates that share no common factor with the quantum.
         */
        private static WorldPoint walkAnchorAt(int sample) {
            return new WorldPoint(
                    600.0 + sample * 7.13,
                    -400.0 + sample * 4.37,
                    sample * 11.91);
        }

        /** The target, holding station dead ahead of that hull, so the range never changes. */
        private static WorldPoint walkTruthAt(int sample) {
            WorldPoint anchor = walkAnchorAt(sample);
            return new WorldPoint(anchor.x(), anchor.y(), anchor.z() - WALK_STANDOFF_METRES);
        }

        /**
         * One truth position per sample: a contact walking outward along the boresight while
         * sliding further off it, alternating which side of each axis plane it passes.
         *
         * <p>The second term is what makes the sample worth anything, and a first draft without it
         * was worthless. The quantum is a fixed fraction of the range, so a contact dead ahead has
         * {@code z / quantum} very nearly constant however far away it is — the reduction gets
         * exercised at one phase of the grid, over and over, and a mean taken over that says
         * nothing about the grid. Sliding off the boresight breaks the tie: {@code z / quantum}
         * scales with the cosine of the aspect, so sweeping the aspect across the arc sweeps the
         * phase through about four whole quanta while range sweeps x and y through nine and twelve
         * more. The walk stays inside the survey array's 35 degree half-arc with about three
         * degrees to spare at the last sample, which is what bounds it rather than the signal
         * floor.
         *
         * <p>The alternating signs cost nothing — they leave the range and the aspect untouched,
         * so every sample earns the same kind of return — and they put truth on both sides of two
         * axis planes, which is where a reduction with a preferred world direction shows itself.
         * But be clear about what they buy: for any odd quantiser the ± pairs cancel each other, so
         * the x and y means here largely re-test oddness, which
         * {@link #mirroringTheWholeEngagementMirrorsTheBeliefExactly} proves exactly and far better.
         * Only z is monotone and single-signed, and four quanta is a thin equidistribution test.
         * {@link #aMonotoneWalkAcrossTheGridAveragesToZeroToo} is the one that does that job
         * properly, and this case is kept because a realistic sweep varies its range and quantum
         * from sample to sample where that one deliberately does not.
         */
        private static WorldPoint truthAt(int sample) {
            double depth = 300.0 + sample * 12.0;
            // 1.1 to 31.6 degrees off the boresight, inside the survey array's 35 degree half-arc
            // with enough margin that the weakest return here is still well clear of the
            // detection floor.
            double spread = 0.02 + sample * 0.005;
            double sway = sample % 2 == 0 ? 1.0 : -1.0;
            double tilt = sample % 3 == 0 ? -1.0 : 1.0;
            return new WorldPoint(
                    sway * 0.8 * spread * depth,
                    tilt * 0.6 * spread * depth,
                    -depth);
        }

        /**
         * One believed velocity per sample, on a grid a quarter the size of the position grid and
         * swept the same way: each component crosses zero and covers a dozen or more quanta as the
         * range, and with it the quantum, grows.
         */
        private static WorldVector velocityAt(int sample) {
            return new WorldVector(
                    -60.0 + sample * 1.01,
                    55.0 - sample * 0.93,
                    -40.0 + sample * 0.67);
        }

        @Test
        void theSignedErrorAveragesToZeroOnEveryAxis() {
            double sumX = 0.0;
            double sumY = 0.0;
            double sumZ = 0.0;
            double sumQuantum = 0.0;
            int positive = 0;
            int negative = 0;
            for (int sample = 0; sample < SAMPLES; sample++) {
                WorldPoint truth = truthAt(sample);
                ContactRecord record = observed(truth);
                WorldPoint believed = record.estimate().position();
                sumX += believed.x() - truth.x();
                sumY += believed.y() - truth.y();
                sumZ += believed.z() - truth.z();
                sumQuantum += record.estimate().positionSigmaMetres();
                if (believed.z() > truth.z()) {
                    positive++;
                } else if (believed.z() < truth.z()) {
                    negative++;
                }
            }
            double quantum = sumQuantum / SAMPLES;
            // A tenth of a quantum. Flooring's mean is half a quantum short on every axis, so this
            // is a five-fold margin against the defect and a loose bound on the sampling noise a
            // finite, deterministic sample leaves behind.
            double bound = quantum / 10.0;
            assertMeanIsUnbiased("x", sumX / SAMPLES, bound);
            assertMeanIsUnbiased("y", sumY / SAMPLES, bound);
            assertMeanIsUnbiased("z", sumZ / SAMPLES, bound);
            assertTrue(positive > 0 && negative > 0,
                    "the error must fall on both sides of the truth, not one; got "
                            + positive + " long and " + negative + " short of " + SAMPLES);
        }

        private static void assertMeanIsUnbiased(String axis, double mean, double bound) {
            assertTrue(Math.abs(mean) <= bound,
                    "mean signed error on " + axis + " is " + mean
                            + " m, which is not within " + bound + " m of zero");
        }

        /**
         * The equidistribution test proper: one engagement, slid bodily through the world.
         *
         * <p>Two independent reviews of Issue #174 disagreed about how to test the zero mean, and
         * both were half right. One asked for a sample symmetric about the origin, asserting the
         * signed error sums to exactly zero. That is a trap: for any odd quantiser the ± pairs
         * cancel by construction, so a symmetric sample proves oddness — which
         * {@link #mirroringTheWholeEngagementMirrorsTheBeliefExactly} already proves exactly — and
         * says nothing about whether the error is spread evenly across a grid cell. The other
         * observed that {@link #theSignedErrorAveragesToZeroOnEveryAxis} leans on exactly that
         * cancellation for x and y, and that its one genuinely monotone axis covers about four
         * quanta, which is thin. This case is the answer to the second.
         *
         * <p>The observer, its array and the target hold a fixed formation — same stand-off, same
         * bearing, same aspect — and the whole formation walks through the world. The range is
         * therefore identical at every sample, so the quantum is one constant double rather than a
         * moving target, and the case asserts that rather than assuming it. The x axis stays
         * strictly positive across all two hundred samples and crosses about 128 quanta in steps
         * incommensurate with the grid, so its mean can only come out near zero if the error really
         * is spread across the cell. No sign cancellation is available to it.
         */
        @Test
        void aMonotoneWalkAcrossTheGridAveragesToZeroToo() {
            double sumX = 0.0;
            double sumY = 0.0;
            double sumZ = 0.0;
            double quantum = Double.NaN;
            for (int sample = 0; sample < WALK_SAMPLES; sample++) {
                WorldPoint truth = walkTruthAt(sample);
                assertTrue(truth.x() > 0.0, "the x axis must stay one side of the origin");
                ContactRecord record = observed(
                        walkAnchorAt(sample), FORWARD_ARRAY_CELL, FORWARD_FACING,
                        truth, WorldVector.ZERO);
                WorldPoint believed = record.estimate().position();
                if (sample == 0) {
                    quantum = record.estimate().positionSigmaMetres();
                } else {
                    assertEquals(quantum, record.estimate().positionSigmaMetres(),
                            "the walk must hold the quantum constant, or it is not a grid test");
                }
                sumX += believed.x() - truth.x();
                sumY += believed.y() - truth.y();
                sumZ += believed.z() - truth.z();
            }
            // A fiftieth of a quantum. This is a stricter bound than the varying-range case can
            // carry, and it is affordable for the same reason the case exists: a constant quantum
            // and an incommensurate step make the phases a low-discrepancy sequence rather than a
            // random one, so the residual falls off far faster than the square root of the sample
            // size. Flooring's mean is half a quantum, twenty-five times this bound.
            double bound = quantum / 50.0;
            assertMeanIsUnbiased("walked x", sumX / WALK_SAMPLES, bound);
            assertMeanIsUnbiased("walked y", sumY / WALK_SAMPLES, bound);
            assertMeanIsUnbiased("walked z", sumZ / WALK_SAMPLES, bound);
        }

        @Test
        void noAxisIsEverWrongByMoreThanHalfTheQuantumItReports() {
            for (int sample = 0; sample < SAMPLES; sample++) {
                WorldPoint truth = truthAt(sample);
                ContactRecord record = observed(truth);
                WorldPoint believed = record.estimate().position();
                // Half a quantum is the bound a nearest-quantum reduction guarantees, and a
                // coordinate exactly on a half-quantum is allowed to sit exactly on it. The slack
                // is relative rather than absolute because the error it absorbs is: rint(v/q)*q is
                // the nearest grid point but almost never an exact multiple of q in binary, so the
                // subtraction below carries a rounding error proportional to the magnitudes
                // involved. An absolute epsilon would be too generous near the origin and too mean
                // far from it.
                double half = record.estimate().positionSigmaMetres() / 2.0 * (1.0 + 1.0e-12);
                assertAxisWithin("x", believed.x() - truth.x(), half, sample);
                assertAxisWithin("y", believed.y() - truth.y(), half, sample);
                assertAxisWithin("z", believed.z() - truth.z(), half, sample);
            }
        }

        private static void assertAxisWithin(String axis, double error, double half, int sample) {
            assertTrue(Math.abs(error) <= half,
                    "sample " + sample + " is " + error + " m out on " + axis
                            + ", past the " + half + " m half-quantum bound");
        }

        /**
         * The velocity reduction is the same quantiser on a quarter-size grid, and it floored too.
         * A believed velocity biased one way in the world is worse than a biased position, because
         * a guided round integrates it: the lead grows with time of flight.
         */
        @Test
        void theVelocityReductionIsUnbiasedTheSameWay() {
            double sumX = 0.0;
            double sumY = 0.0;
            double sumZ = 0.0;
            double sumQuantum = 0.0;
            for (int sample = 0; sample < SAMPLES; sample++) {
                WorldPoint truth = truthAt(sample);
                WorldVector velocity = velocityAt(sample);
                ContactRecord record = observed(truth, velocity);
                WorldVector believed = record.estimate().velocity();
                sumX += believed.x() - velocity.x();
                sumY += believed.y() - velocity.y();
                sumZ += believed.z() - velocity.z();
                sumQuantum += record.estimate().velocitySigmaMetresPerSecond();
            }
            double bound = sumQuantum / SAMPLES / 10.0;
            assertMeanIsUnbiased("velocity x", sumX / SAMPLES, bound);
            assertMeanIsUnbiased("velocity y", sumY / SAMPLES, bound);
            assertMeanIsUnbiased("velocity z", sumZ / SAMPLES, bound);
        }

        /**
         * The property the mean is evidence for, stated exactly: the reduction knows nothing about
         * where in the world the engagement is.
         *
         * <p>Reflect the observer, its array, its facing and the target through the world origin
         * and every quantity the estimate is built from is preserved exactly — the range is a
         * length, the aspect is an angle between two vectors that both flipped — so the same tier
         * is earned at the same confidence and the quantum is the same double. Not every
         * observer-relative quantity: the bearing is exactly 180 degrees apart, as it must be, and
         * a mirrored engagement discloses a different {@code BEARING} bucket. That is why this case
         * compares the estimate and not the whole believed set. The belief must be the exact
         * reflection of the belief in the unmirrored engagement. Flooring fails it on every axis at
         * once, because {@code floor(-v)} is not {@code -floor(v)}.
         */
        @Test
        void mirroringTheWholeEngagementMirrorsTheBeliefExactly() {
            WorldPoint truth = new WorldPoint(-83.4, -46.7, -511.25);
            assertEquals(negated(mirroredBeliefOf(truth)), beliefOf(truth),
                    "a belief must mirror with the engagement that produced it");
        }

        /**
         * The same property where it is easiest to lose: an axis the reduction takes to zero.
         *
         * <p>A first version of the quantiser normalised the negative zero away, and this case is
         * what an independent review of Issue #174 asked for in place of the assertion that used to
         * stand here excluding it. {@code WorldPoint} is a record, so {@code equals} compares
         * doubles by their bits and {@code -0.0} is not {@code 0.0}: normalising made the mirror of
         * a belief with a zero axis stop being the belief of the mirrored engagement, for a
         * cosmetic gain. A believed {@code -0.0} metres is the same point and the same error as
         * {@code 0.0}, and the guarantee is worth more without an exception in it.
         */
        @Test
        void aBeliefOnAnAxisPlaneMirrorsExactlyToo() {
            // x is well inside half a quantum of the origin at this range, so it reduces to a
            // signed zero; y and z do not, so the case still exercises ordinary axes beside it.
            WorldPoint truth = new WorldPoint(-0.4, -46.7, -511.25);
            WorldPoint believed = beliefOf(truth);
            assertEquals(0.0, Math.abs(believed.x()), "the fixture must reduce x to a zero");
            assertEquals(negated(mirroredBeliefOf(truth)), believed,
                    "a zero axis must mirror like any other");
        }

        private static WorldPoint beliefOf(WorldPoint truth) {
            return observed(OBSERVER_ANCHOR, FORWARD_ARRAY_CELL, FORWARD_FACING,
                    truth, WorldVector.ZERO).estimate().position();
        }

        private static WorldPoint mirroredBeliefOf(WorldPoint truth) {
            return observed(negated(OBSERVER_ANCHOR), MIRRORED_ARRAY_CELL, MIRRORED_FACING,
                    negated(truth), WorldVector.ZERO).estimate().position();
        }

        /** Unchanged by Issue #174, and the reason the reduction may not reach for randomness. */
        @Test
        void twoObserversWhoEarnedTheSameTierStillGetTheSameAnswer() {
            SweepFixtures.World fixture = engagement(
                    OBSERVER_ANCHOR, FORWARD_ARRAY_CELL, FORWARD_FACING,
                    truthAt(37), WorldVector.ZERO);
            ObserverContext science = seat(fixture, 1L);
            ObserverContext tactical = SweepFixtures.observer(
                    2L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical());
            fixture.ledger.register(tactical);
            fixture.sweep.tick(new TickStamp(10L));
            ContactRecord first = contact(fixture, science);
            ContactRecord second = contact(fixture, tactical);
            assertEquals(first.tier(), second.tier());
            assertEquals(first.estimate(), second.estimate(),
                    "the reduction must not be a function of the observer");
        }

        /** The same sweep, run twice from scratch, must produce the same belief bit for bit. */
        @Test
        void theSameEngagementReducesIdenticallyEveryTime() {
            WorldPoint truth = truthAt(53);
            assertEquals(observed(truth).estimate(), observed(truth).estimate(),
                    "the reduction must be reproducible, which is what survives a restart");
        }

        private static WorldPoint negated(WorldPoint point) {
            return new WorldPoint(-point.x(), -point.y(), -point.z());
        }

        private static ContactRecord observed(WorldPoint truth) {
            return observed(truth, WorldVector.ZERO);
        }

        private static ContactRecord observed(WorldPoint truth, WorldVector velocity) {
            return observed(
                    OBSERVER_ANCHOR, FORWARD_ARRAY_CELL, FORWARD_FACING, truth, velocity);
        }

        private static ContactRecord observed(
                WorldPoint anchor,
                BlockCell arrayCell,
                ModelVector facing,
                WorldPoint truth,
                WorldVector velocity) {
            SweepFixtures.World fixture =
                    engagement(anchor, arrayCell, facing, truth, velocity);
            ObserverContext science = seat(fixture, 1L);
            fixture.sweep.tick(new TickStamp(10L));
            return contact(fixture, science);
        }

        private static SweepFixtures.World engagement(
                WorldPoint anchor,
                BlockCell arrayCell,
                ModelVector facing,
                WorldPoint truth,
                WorldVector velocity) {
            SweepFixtures.World fixture = new SweepFixtures.World();
            SweepFixtures.install(fixture.registry, SweepFixtures.OBSERVER_SHIP,
                    SensorTypes.SURVEY_ARRAY, arrayCell, facing,
                    new ComponentHealth(100, 100),
                    Optional.of(new SensorExtension(SensorTypes.SURVEY_ARRAY, SensorMode.ACTIVE)));
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, anchor);
            fixture.world.present(new SensorCandidate(
                    SweepFixtures.TARGET_SHIP, truth, velocity, 48.0, EmissionProfile.SILENT));
            return fixture;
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

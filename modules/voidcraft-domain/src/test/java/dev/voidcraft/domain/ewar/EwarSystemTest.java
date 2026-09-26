package dev.voidcraft.domain.ewar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.sensor.SpoofEffect;
import dev.voidcraft.domain.sensor.SpoofOverlay;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #36: emitters cost power and heat, produce a bounded interference field and a bounded
 * degradation of their own hull's returns, and reach nothing belonging to the ship they are
 * interfering with.
 */
class EwarSystemTest {

    private static final TickStamp TICK = new TickStamp(40L);

    private static EwarField solveAndBuild(EwarFixtures.World fixture, TickStamp now) {
        fixture.system.solve(EwarFixtures.JAMMER_SHIP, now);
        return fixture.system.buildField(now);
    }

    @Nested
    @DisplayName("power, heat and damage decide whether an emitter radiates at all")
    class Hardware {

        @Test
        @DisplayName("an emitter in standby asks for nothing and radiates nothing")
        void standbyIsFree() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.STANDBY);
            assertEquals(0, fixture.system.declareDemand(EwarFixtures.JAMMER_SHIP, TICK));
            assertEquals(0, fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK));
            assertEquals(0, fixture.system.buildField(TICK).size());
        }

        @Test
        @DisplayName("a barrage emitter declares its tuned continuous draw")
        void anEmittingArrayIsALoad() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            ComponentRecord jammer =
                    EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            assertEquals(EwarTypes.JAMMER_TUNING.powerDrawWatts(),
                    fixture.system.declareDemand(EwarFixtures.JAMMER_SHIP, TICK));
            assertEquals(EwarTypes.JAMMER_TUNING.powerDrawWatts(),
                    fixture.system.demandOf(EwarFixtures.JAMMER_SHIP, jammer.key()));
        }

        /**
         * The brown-out. Demand is what the emitter asked for and is unchanged; what it radiates is
         * decided by what the reactor actually served, which is the distinction that makes losing
         * power visible rather than described.
         */
        @Test
        @DisplayName("an emitter the reactor did not serve asks anyway and radiates nothing")
        void anUnservedEmitterIsSilent() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            ComponentRecord jammer =
                    EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            fixture.power.serve(jammer.key(), 0);
            assertEquals(EwarTypes.JAMMER_TUNING.powerDrawWatts(),
                    fixture.system.declareDemand(EwarFixtures.JAMMER_SHIP, TICK));
            assertEquals(0, fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK));
            assertEquals(0, fixture.system.buildField(TICK).size());
        }

        @Test
        @DisplayName("an emitter damaged past its tuned floor is silent and stops being a load")
        void aBrokenEmitterIsSilent() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE,
                    new ComponentHealth(20, 100));
            assertEquals(0, fixture.system.declareDemand(EwarFixtures.JAMMER_SHIP, TICK));
            assertEquals(0, fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK));
        }

        /**
         * The defect {@code LauncherSystem}'s magazine loop documents: a component rewritten every
         * tick bumps its revision and marks its ship persistence-dirty forever, for no state change
         * at all.
         */
        @Test
        @DisplayName("an emitter whose state does not change never bumps its revision")
        void anIdleEmitterDoesNotChurn() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            ComponentRecord jammer =
                    EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            for (long tick = 40L; tick < 120L; tick++) {
                fixture.system.solve(EwarFixtures.JAMMER_SHIP, new TickStamp(tick));
            }
            assertEquals(jammer.revision(), fixture.reread(jammer.key()).revision());
        }

        @Test
        @DisplayName("an emitter driven past its heat limit trips to standby exactly once")
        void aSaturatedEmitterTripsAndStaysTripped() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            fixture.jammerTuning = EwarFixtures.RUNAWAY_TUNING;
            ComponentRecord jammer =
                    EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            int radiatingTicks = 0;
            for (long tick = 40L; tick < 140L; tick++) {
                radiatingTicks += fixture.system.solve(EwarFixtures.JAMMER_SHIP, new TickStamp(tick));
            }
            assertTrue(radiatingTicks > 0, "it should have jammed before it cooked itself");
            ComponentRecord tripped = fixture.reread(jammer.key());
            assertEquals(EwarMode.STANDBY,
                    ((EwarExtension) tripped.extension().orElseThrow()).mode());
            assertEquals(jammer.revision().next(), tripped.revision(),
                    "a trip is one committed change, not one a tick for as long as it is hot");
        }
    }

    @Nested
    @DisplayName("the field is rebuilt each tick from real geometry")
    class Field {

        @Test
        @DisplayName("barrage noise lands on a neighbouring hull's suite and on no lock")
        void barrageRaisesANeighboursNoiseFloor() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            EwarField field = solveAndBuild(fixture, TICK);
            assertTrue(field.againstSuite(EwarFixtures.VICTIM_SHIP, TICK) > 0);
            assertEquals(0, field.againstLock(
                    EwarFixtures.VICTIM_SEAT, EwarFixtures.JAMMER_SHIP, TICK));
        }

        @Test
        @DisplayName("a jammer on a hull whose model space is a far shipyard still reaches its neighbour")
        void aJammerInAFarShipyardStillReachesItsNeighbour() {
            // Issue #171: on Valkyrien Skies a hull's model space is its shipyard, so the model
            // origin mapped to world space lies tens of millions of metres from the hull, and asking
            // for hulls within reach of that point found none.
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            BlockCell shipyard = new BlockCell(-28_669_960, 144, 12_290_044);
            fixture.world.at(EwarFixtures.JAMMER_SHIP, EwarFixtures.origin(), shipyard.centreInModel());
            EwarFixtures.install(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarTypes.JAMMER_ARRAY, shipyard,
                    new ModelVector(0, 0, -1), new ComponentHealth(100, 100),
                    Optional.of(new EwarExtension(EwarTypes.JAMMER_ARRAY, EwarMode.BARRAGE)));

            EwarField field = solveAndBuild(fixture, TICK);

            assertTrue(field.againstSuite(EwarFixtures.VICTIM_SHIP, TICK) > 0,
                    "the victim 400 m ahead of the hull is inside the jammer's reach");
        }

        @Test
        @DisplayName("interference falls away with range and stops at the emitter's reach")
        void interferenceFallsOffWithRange() {
            EwarFixtures.World close = new EwarFixtures.World().laidOut(400.0);
            EwarFixtures.jammer(close.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            EwarFixtures.World far = new EwarFixtures.World().laidOut(1200.0);
            EwarFixtures.jammer(far.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            EwarFixtures.World beyond = new EwarFixtures.World().laidOut(1600.0);
            EwarFixtures.jammer(beyond.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);

            int near = solveAndBuild(close, TICK).againstSuite(EwarFixtures.VICTIM_SHIP, TICK);
            int distant = solveAndBuild(far, TICK).againstSuite(EwarFixtures.VICTIM_SHIP, TICK);
            int outside = solveAndBuild(beyond, TICK).againstSuite(EwarFixtures.VICTIM_SHIP, TICK);
            assertTrue(near > distant, "closer must be worse: " + near + " against " + distant);
            assertTrue(distant > 0);
            assertEquals(0, outside, "an emitter out of range is not a weak emitter");
        }

        @Test
        @DisplayName("targeted jamming reaches every seat aboard the hull it is pointed at")
        void targetedJammingIsKeyedPerSeat() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            fixture.seats.put(EwarFixtures.VICTIM_SHIP,
                    List.of(EwarFixtures.VICTIM_SEAT, EwarFixtures.VICTIM_SECOND_SEAT));
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.TARGETED);
            EwarField field = solveAndBuild(fixture, TICK);
            assertTrue(field.againstLock(
                    EwarFixtures.VICTIM_SEAT, EwarFixtures.JAMMER_SHIP, TICK) > 0);
            assertTrue(field.againstLock(
                    EwarFixtures.VICTIM_SECOND_SEAT, EwarFixtures.JAMMER_SHIP, TICK) > 0);
            assertEquals(0, field.againstSuite(EwarFixtures.VICTIM_SHIP, TICK),
                    "a beam pointed at one shooter is not a raised noise floor for everyone");
        }

        @Test
        @DisplayName("a hull outside the emitter's arc is not jammed at all")
        void aHullOutsideTheArcIsUntouched() {
            EwarFixtures.World fixture = new EwarFixtures.World();
            fixture.world.at(EwarFixtures.JAMMER_SHIP, EwarFixtures.origin());
            WorldPoint abeam = new WorldPoint(400, 64, 0);
            fixture.world.present(EwarFixtures.hull(EwarFixtures.VICTIM_SHIP, abeam));
            fixture.seats.put(EwarFixtures.VICTIM_SHIP, List.of(EwarFixtures.VICTIM_SEAT));
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.TARGETED);
            EwarField field = solveAndBuild(fixture, TICK);
            assertEquals(0, field.againstLock(
                    EwarFixtures.VICTIM_SEAT, EwarFixtures.JAMMER_SHIP, TICK));
        }

        @Test
        @DisplayName("a hull whose frame cannot be resolved contributes nothing")
        void anUnresolvableHullContributesNothing() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            fixture.world.lose(EwarFixtures.JAMMER_SHIP);
            assertEquals(0, solveAndBuild(fixture, TICK).size());
        }

        @Test
        @DisplayName("a jammer that is switched off stops jamming on the next tick")
        void theFieldIsRebuiltRatherThanUpdated() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            ComponentRecord jammer =
                    EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            assertTrue(solveAndBuild(fixture, TICK)
                    .againstSuite(EwarFixtures.VICTIM_SHIP, TICK) > 0);

            ComponentRecord live = fixture.reread(jammer.key());
            fixture.registry.update(
                    live.key(),
                    EwarFixtures.JAMMER_SHIP,
                    live.revision(),
                    live.health(),
                    live.operatingState(),
                    Optional.of(new EwarExtension(EwarTypes.JAMMER_ARRAY, EwarMode.STANDBY)),
                    ComponentCause.EXPLICIT_MUTATION,
                    TICK).orElseThrow();

            TickStamp next = TICK.next();
            assertEquals(0, solveAndBuild(fixture, next).againstSuite(
                    EwarFixtures.VICTIM_SHIP, next));
        }

        /**
         * A tick nobody solved is a tick nobody is jamming on. Answering it out of the previous
         * tick's measurements would keep a jammer that has since been shot off running.
         */
        @Test
        @DisplayName("a tick on which nothing was solved reports no interference")
        void anUnsolvedTickIsQuiet() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            assertTrue(solveAndBuild(fixture, TICK)
                    .againstSuite(EwarFixtures.VICTIM_SHIP, TICK) > 0);
            TickStamp next = TICK.next();
            assertEquals(0, fixture.system.buildField(next)
                    .againstSuite(EwarFixtures.VICTIM_SHIP, next));
        }

        @Test
        @DisplayName("the hulls one emitter is measured against come from a bounded query")
        void theCandidateQueryIsBounded() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            EwarFixtures.decoyLauncher(
                    fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            solveAndBuild(fixture, TICK);
            assertEquals(1, fixture.world.candidateQueries,
                    "one bounded query per emitting hull, not one per emitter");
        }
    }

    @Nested
    @DisplayName("barrage jamming finally drives the spoof overlay")
    class Overlay {

        @Test
        @DisplayName("a jamming hull's own returns are capped in depth and in confidence")
        void barrageDegradesItsOwnHullsReturns() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK);
            SpoofOverlay overlay = new SpoofOverlay();
            assertEquals(1, fixture.system.installSpoofEffects(overlay, TICK));
            SpoofEffect effect =
                    overlay.effectOn(EwarFixtures.VICTIM_SHIP, EwarFixtures.JAMMER_SHIP, TICK).orElseThrow();
            assertNotEquals(ScanTier.DEEP, effect.tierCap(),
                    "a hull under barrage must be harder to analyse than a quiet one");
            assertTrue(effect.confidenceCap().permille() < 1000);
            assertTrue(effect.suppressed().isEmpty(),
                    "noise makes every reading worse; it does not choose which fact to hide");
            assertTrue(effect.falseEstimate().isEmpty(),
                    "barrage raises a noise floor; moving a hull is a decoy's job");
        }

        @Test
        @DisplayName("an effect lapses on the following tick rather than having to be revoked")
        void effectsLapseWithTheTick() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK);
            SpoofOverlay overlay = new SpoofOverlay();
            fixture.system.installSpoofEffects(overlay, TICK);
            assertTrue(overlay.effectOn(EwarFixtures.VICTIM_SHIP, EwarFixtures.JAMMER_SHIP, TICK.next()).isEmpty());
        }

        @Test
        @DisplayName("barrage degradation falls off with range, like the field it comes from")
        void degradationFallsOffWithRange() {
            int near = capAt(100.0);
            int far = capAt(2000.0);
            assertTrue(near < far,
                    "an observer alongside a jammer read a cap of " + near + " and one far away "
                            + near + " as well; barrage that ignores range degrades a distant scan "
                            + "exactly as much as an adjacent one, which is the defect this closes");
        }

        @Test
        @DisplayName("a hull beyond the emitter's reach is not degraded at all")
        void beyondReachIsUntouched() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(100_000.0);
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK);
            SpoofOverlay overlay = new SpoofOverlay();
            assertEquals(0, fixture.system.installSpoofEffects(overlay, TICK),
                    "an emitter out of range is not a weak emitter, it is no emitter");
            assertTrue(overlay
                    .effectOn(EwarFixtures.VICTIM_SHIP, EwarFixtures.JAMMER_SHIP, TICK).isEmpty());
        }

        @Test
        @DisplayName("the overlay and the interference field agree about one emitter's effect")
        void theTwoHalvesOfOneEmitterAgree() {
            for (double metres : new double[] {100.0, 400.0, 900.0}) {
                EwarFixtures.World fixture = new EwarFixtures.World().laidOut(metres);
                EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
                fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK);
                SpoofOverlay overlay = new SpoofOverlay();
                fixture.system.installSpoofEffects(overlay, TICK);
                InterferenceBand fromField = fixture.system.buildField(TICK)
                        .bandAgainstSuite(EwarFixtures.VICTIM_SHIP, TICK);
                InterferenceBand fromOverlay = overlay
                        .effectOn(EwarFixtures.VICTIM_SHIP, EwarFixtures.JAMMER_SHIP, TICK)
                        .map(effect -> bandOfCap(effect.confidenceCap().permille()))
                        .orElse(InterferenceBand.NONE);
                assertEquals(fromField, fromOverlay,
                        "at " + metres + "m the suite was told band " + fromField + " while the "
                                + "overlay degraded the same hull's returns as band " + fromOverlay
                                + "; the two halves of one emitter's effect must not disagree");
            }
        }

        @Test
        @DisplayName("a jammer built by a player jams a hull at its own altitude")
        void aPlacedJammerReachesALevelHull() {
            // The forward vector EwarDiscoveryRules gives a placed block, not the fixture's own
            // "facing dead ahead". Every other test in this file aims the jammer at the victim,
            // so none of them could see that a rule-authored emitter points somewhere else.
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(300.0);
            EwarFixtures.install(fixture.registry, EwarFixtures.JAMMER_SHIP,
                    EwarTypes.JAMMER_ARRAY, new BlockCell(0, 0, 0),
                    EwarDiscoveryRules.placementForward(),
                    new dev.voidcraft.model.component.ComponentHealth(100, 100),
                    Optional.of(new EwarExtension(EwarTypes.JAMMER_ARRAY, EwarMode.BARRAGE)));
            fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK);

            SpoofOverlay overlay = new SpoofOverlay();
            int installed = fixture.system.installSpoofEffects(overlay, TICK);
            InterferenceBand band = fixture.system.buildField(TICK)
                    .bandAgainstSuite(EwarFixtures.VICTIM_SHIP, TICK);
            assertTrue(installed > 0 && band != InterferenceBand.NONE,
                    "a jammer array a player actually built, 300m from a hull at its own altitude, "
                            + "installed " + installed + " effects and landed band " + band
                            + ". Barrage is wide-area noise and a player has no way to aim a "
                            + "placed block, so a hull level with one must still be jammed");
        }

        @Test
        @DisplayName("two jammers do not make the field and the overlay disagree")
        void twoJammersStillAgree() {
            for (double metres : new double[] {100.0, 400.0, 700.0, 1000.0}) {
                EwarFixtures.World fixture = new EwarFixtures.World().laidOut(metres);
                EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
                EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
                fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK);
                SpoofOverlay overlay = new SpoofOverlay();
                fixture.system.installSpoofEffects(overlay, TICK);

                InterferenceBand suiteBand = fixture.system.buildField(TICK)
                        .bandAgainstSuite(EwarFixtures.VICTIM_SHIP, TICK);
                InterferenceBand capBand = overlay
                        .effectOn(EwarFixtures.VICTIM_SHIP, EwarFixtures.JAMMER_SHIP, TICK)
                        .map(effect -> bandOfCap(effect.confidenceCap().permille()))
                        .orElse(InterferenceBand.NONE);
                assertEquals(suiteBand, capBand,
                        "at " + metres + "m with two emitters the suite was told " + suiteBand
                                + " and the overlay applied " + capBand + ". The field combines "
                                + "every emitter onto the victim; a cap derived from one emitter's "
                                + "own landed strength diverges from it the moment there are two, "
                                + "which is the disagreement this was supposed to close");
            }
        }

        @Test
        @DisplayName("the whole measurement is still one candidate query per emitting hull")
        void bothConsumersShareOneQuery() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK);
            fixture.system.buildField(TICK);
            fixture.system.installSpoofEffects(new SpoofOverlay(), TICK);
            assertEquals(1, fixture.world.candidateQueries,
                    "the field and the overlay are two readings of one measurement, not two "
                            + "measurements; " + fixture.world.candidateQueries + " queries means "
                            + "a second scan of the neighbourhood crept back in");
        }

        @Test
        @DisplayName("the cap discloses the suite band the victim already had, and nothing further")
        void theCapDisclosesNothingTheSuiteBandDidNot() {
            for (int health = 100; health >= 40; health -= 5) {
                for (double metres : new double[] {50.0, 200.0, 500.0, 900.0, 1300.0}) {
                    EwarFixtures.World fixture = new EwarFixtures.World().laidOut(metres);
                    EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP,
                            EwarMode.BARRAGE,
                            new dev.voidcraft.model.component.ComponentHealth(health, 100));
                    fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK);
                    SpoofOverlay overlay = new SpoofOverlay();
                    fixture.system.installSpoofEffects(overlay, TICK);

                    InterferenceBand suiteBand = fixture.system.buildField(TICK)
                            .bandAgainstSuite(EwarFixtures.VICTIM_SHIP, TICK);
                    InterferenceBand capBand = overlay
                            .effectOn(EwarFixtures.VICTIM_SHIP, EwarFixtures.JAMMER_SHIP, TICK)
                            .map(effect -> bandOfCap(effect.confidenceCap().permille()))
                            .orElse(InterferenceBand.NONE);
                    assertEquals(suiteBand, capBand,
                            "at health " + health + " and " + metres + "m the victim's own suite "
                                    + "reported " + suiteBand + " while the cap on their contact "
                                    + "carried " + capBand + ". A cap derived from one emitter's "
                                    + "landed strength steps at a separation that is a monotone "
                                    + "function of that emitter's health, so a victim who "
                                    + "manoeuvres and bisects the boundary recovers a DEEP, "
                                    + "role-gated field at BASIC — which ADR-0040 D7 forbids. The "
                                    + "cap must carry the aggregate the observer already had.");
                }
            }
        }

        /** The confidence cap one victim reads at one separation, or 1000 when untouched. */
        private int capAt(double metres) {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(metres);
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK);
            SpoofOverlay overlay = new SpoofOverlay();
            fixture.system.installSpoofEffects(overlay, TICK);
            return overlay.effectOn(EwarFixtures.VICTIM_SHIP, EwarFixtures.JAMMER_SHIP, TICK)
                    .map(effect -> effect.confidenceCap().permille())
                    .orElse(1000);
        }

        /** The band a cap was derived from, which is the only thing a cap is allowed to carry. */
        private InterferenceBand bandOfCap(int permille) {
            return switch (permille) {
                case 300 -> InterferenceBand.SEVERE;
                case 550 -> InterferenceBand.MODERATE;
                case 800 -> InterferenceBand.LIGHT;
                default -> InterferenceBand.NONE;
            };
        }

        @Test
        @DisplayName("a ship with nothing emitting installs no effect at all")
        void aQuietShipInstallsNothing() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.STANDBY);
            fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK);
            assertEquals(0, fixture.system.installSpoofEffects(new SpoofOverlay(), TICK));
        }

        @Test
        @DisplayName("a beam pointed at one shooter does not degrade everyone else's scans")
        void targetedJammingInstallsNoEffect() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.TARGETED);
            fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK);
            assertEquals(0, fixture.system.installSpoofEffects(new SpoofOverlay(), TICK));
        }
    }

    @Nested
    @DisplayName("electronic warfare changes belief and nothing else")
    class Separation {

        /**
         * The issue's central invariant. The jammed ship's hardware is not an argument to anything
         * this system does, so the only way it could be written is by accident — and it is not.
         */
        @Test
        @DisplayName("nothing on the interfered-with hull is ever written")
        void theVictimsComponentsAreNeverTouched() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            ComponentRecord victimArray = EwarFixtures.install(
                    fixture.registry,
                    EwarFixtures.VICTIM_SHIP,
                    SensorTypes.SURVEY_ARRAY,
                    new BlockCell(0, 0, 0),
                    new ModelVector(0, 0, -1),
                    new ComponentHealth(100, 100),
                    Optional.of(new SensorExtension(SensorTypes.SURVEY_ARRAY, SensorMode.ACTIVE)));

            for (long tick = 40L; tick < 120L; tick++) {
                TickStamp now = new TickStamp(tick);
                fixture.system.declareDemand(EwarFixtures.JAMMER_SHIP, now);
                fixture.system.solve(EwarFixtures.JAMMER_SHIP, now);
                fixture.system.solve(EwarFixtures.VICTIM_SHIP, now);
                fixture.system.buildField(now);
                fixture.system.installSpoofEffects(new SpoofOverlay(), now);
            }

            ComponentRecord after = fixture.reread(victimArray.key());
            assertEquals(victimArray.revision(), after.revision());
            assertEquals(victimArray.health(), after.health());
            assertEquals(victimArray.extension(), after.extension());
            assertFalse(fixture.registry.dirtyShips().contains(EwarFixtures.VICTIM_SHIP)
                    && !fixture.registry.dirtyShips().contains(EwarFixtures.JAMMER_SHIP),
                    "the interfered-with hull must not be dirtied by jamming alone");
        }

        @Test
        @DisplayName("a hull that stops existing is forgotten whole")
        void aRetiredHullIsForgotten() {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE);
            fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK);
            assertEquals(1, fixture.system.runtime().size());
            assertEquals(1, fixture.system.forgetShip(EwarFixtures.JAMMER_SHIP));
            assertEquals(0, fixture.system.runtime().size());
            assertEquals(0, fixture.system.buildField(TICK).size());
        }
    }

    /**
     * Regression for the leak an adversarial review demonstrated: the confidence cap was
     * {@code 1000 − sourceStrength}, and {@code SpoofOverlay} pins a return's confidence to the cap,
     * so anybody who scanned a jamming hull received an exact number that divided back into the
     * jammer component's health — a deep, role-gated field, handed over at any tier with no role
     * grant. The cap now carries the band and nothing finer.
     *
     * <p>The sweep is over health <em>and</em> separation, which it did not used to be. When the
     * cap was a function of source strength alone, geometry could not appear in it and there was
     * nothing to sweep. Now that degradation falls off with range, the cap is a function of two
     * things, and a cap that carried either finely would be an oracle: on the jammer's health, or —
     * ADR-0040 D7's objection — on the range to the emitter, which is what {@code RANGE_BAND}
     * exists to withhold. Quantising the <em>landed</em> permille rather than the source strength
     * is what keeps both inside the same four buckets.
     */
    @Test
    @DisplayName("the confidence cap discloses the band, never the strength behind it")
    void theConfidenceCapCarriesNoStrength() {
        java.util.Set<Integer> caps = new java.util.HashSet<>();
        int measured = 0;
        for (int health = 100; health >= 31; health--) {
            for (double metres : new double[] {50.0, 150.0, 400.0, 700.0, 1100.0}) {
                EwarFixtures.World fixture = new EwarFixtures.World().laidOut(metres);
                EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE,
                        new dev.voidcraft.model.component.ComponentHealth(health, 100));
                SpoofOverlay overlay = new SpoofOverlay();
                fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK);
                if (fixture.system.installSpoofEffects(overlay, TICK) == 0) {
                    continue;
                }
                measured++;
                caps.add(overlay
                        .effectOn(EwarFixtures.VICTIM_SHIP, EwarFixtures.JAMMER_SHIP, TICK)
                        .orElseThrow()
                        .confidenceCap().permille());
            }
        }
        assertTrue(measured > 100,
                "only " + measured + " of the sweep's combinations produced an effect at all; the "
                        + "assertion below is vacuous unless most of them do");
        assertTrue(caps.size() <= InterferenceBand.BAND_COUNT,
                "the cap took " + caps.size() + " distinct values across seventy jammer healths at "
                        + "five separations; at most one per band may survive, or the cap is the "
                        + "strength and the range in disguise");
    }
}

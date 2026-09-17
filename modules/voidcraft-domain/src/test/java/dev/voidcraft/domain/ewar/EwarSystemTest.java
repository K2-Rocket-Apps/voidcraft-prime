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
                    overlay.effectOn(EwarFixtures.JAMMER_SHIP, TICK).orElseThrow();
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
            assertTrue(overlay.effectOn(EwarFixtures.JAMMER_SHIP, TICK.next()).isEmpty());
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
     */
    @Test
    @DisplayName("the confidence cap discloses the band, never the strength behind it")
    void theConfidenceCapCarriesNoStrength() {
        java.util.Set<Integer> caps = new java.util.HashSet<>();
        for (int health = 100; health >= 31; health--) {
            EwarFixtures.World fixture = new EwarFixtures.World().laidOut(400.0);
            EwarFixtures.jammer(fixture.registry, EwarFixtures.JAMMER_SHIP, EwarMode.BARRAGE,
                    new dev.voidcraft.model.component.ComponentHealth(health, 100));
            SpoofOverlay overlay = new SpoofOverlay();
            fixture.system.solve(EwarFixtures.JAMMER_SHIP, TICK);
            if (fixture.system.installSpoofEffects(overlay, TICK) == 0) {
                continue;
            }
            caps.add(overlay.effectOn(EwarFixtures.JAMMER_SHIP, TICK).orElseThrow()
                    .confidenceCap().permille());
        }
        assertTrue(caps.size() <= InterferenceBand.BAND_COUNT,
                "the cap took " + caps.size() + " distinct values across seventy jammer healths; "
                        + "at most one per band may survive, or the cap is the strength in disguise");
    }
}

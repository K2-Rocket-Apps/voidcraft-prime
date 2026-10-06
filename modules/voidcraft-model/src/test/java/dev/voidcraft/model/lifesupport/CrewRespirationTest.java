package dev.voidcraft.model.lifesupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphere;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0107 D5: what one person's breathing costs the room they are in. */
class CrewRespirationTest {

    private static final AtmosphereTuning TUNING = AtmosphereTuning.defaults();
    private static final int ROOM = CrewRespiration.REFERENCE_VOLUME_CELLS;

    @Test
    @DisplayName("the per-tick rate is derived from the tuning's per-cell gas, not a literal")
    void rateIsDerivedFromTheTuning() {
        double usableShare = TUNING.nominalOxygenFraction()
                - Breathability.MIN_OXYGEN_PARTIAL_PRESSURE_PASCALS / TUNING.nominalPressurePascals();
        double expected = TUNING.nominalMolesPerCell() * ROOM * usableShare
                / CrewRespiration.REFERENCE_ENDURANCE_TICKS;
        assertEquals(expected, CrewRespiration.oxygenMolesPerTick(TUNING), 1e-15);
        // Pinned so a balance pass that moves it does so on purpose: about 3.2 mmol a tick.
        assertEquals(0.0032171, CrewRespiration.oxygenMolesPerTick(TUNING), 1e-7);
        assertEquals(36, ROOM);
        assertEquals(20 * 60 * 20, CrewRespiration.REFERENCE_ENDURANCE_TICKS);
    }

    @Test
    @DisplayName("one person in a sealed 36-cell room at nominal reaches the line in twenty minutes")
    void oneBreatherReachesTheLineInTwentyMinutes() {
        CompartmentAtmosphere room = TUNING.nominalAtmosphere(ROOM);
        int ticks = 0;
        while (breathable(room)) {
            room = CrewRespiration.breathe(room, 1, TUNING);
            ticks++;
            assertTrue(ticks < 100_000, "the room never stopped being breathable");
        }
        assertEquals(CrewRespiration.REFERENCE_ENDURANCE_TICKS, ticks, 2);
    }

    @Test
    @DisplayName("the calibration holds under another tuning, because the rate is derived from it")
    void calibrationFollowsTheTuning() {
        AtmosphereTuning thin = new AtmosphereTuning(
                TUNING.gasConstant(), TUNING.temperatureKelvin(), 90_000.0, 0.25,
                TUNING.doorConductance(), TUNING.ventConductance(), TUNING.breachConductance(),
                TUNING.stabilityFactor(), TUNING.equilibriumPressurePascals(),
                TUNING.conservationTolerance(), TUNING.lifeSupportOxygenRate(),
                TUNING.lifeSupportInertRate(), TUNING.lifeSupportScrubRate(),
                TUNING.lifeSupportWatts());
        CompartmentAtmosphere room = thin.nominalAtmosphere(ROOM);
        int ticks = 0;
        while (Breathability.isBreathable(
                room.pressurePascals(ROOM, thin), room.oxygenFraction())) {
            room = CrewRespiration.breathe(room, 1, thin);
            ticks++;
            assertTrue(ticks < 100_000, "the room never stopped being breathable");
        }
        assertEquals(CrewRespiration.REFERENCE_ENDURANCE_TICKS, ticks, 2);
    }

    @Test
    @DisplayName("breathing turns oxygen into inert gas: pressure holds and the oxygen share falls")
    void breathingKeepsPressureAndLowersTheFraction() {
        CompartmentAtmosphere before = TUNING.nominalAtmosphere(ROOM);
        CompartmentAtmosphere after = CrewRespiration.breathe(before, 3, TUNING);
        double consumed = 3 * CrewRespiration.oxygenMolesPerTick(TUNING);
        assertEquals(before.oxygenMoles() - consumed, after.oxygenMoles(), 1e-12);
        assertEquals(before.inertMoles() + consumed, after.inertMoles(), 1e-12);
        assertEquals(before.totalMoles(), after.totalMoles(), 1e-12);
        assertEquals(before.pressurePascals(ROOM, TUNING), after.pressurePascals(ROOM, TUNING), 1e-9);
        assertTrue(after.oxygenFraction() < before.oxygenFraction());
    }

    @Test
    @DisplayName("a room cannot be breathed below zero oxygen, however many people are in it")
    void oxygenNeverGoesNegative() {
        CompartmentAtmosphere nearlyGone = new CompartmentAtmosphere(1.0e-4, 10.0);
        CompartmentAtmosphere after = CrewRespiration.breathe(nearlyGone, 1_000, TUNING);
        assertEquals(0.0, after.oxygenMoles());
        assertFalse(1.0 / after.oxygenMoles() < 0.0, "never negative zero either");
        assertEquals(10.0 + 1.0e-4, after.inertMoles(), 1e-12);

        CompartmentAtmosphere empty = new CompartmentAtmosphere(0.0, 10.0);
        assertSame(empty, CrewRespiration.breathe(empty, 4, TUNING), "nothing left to breathe");
        assertSame(CompartmentAtmosphere.VACUUM,
                CrewRespiration.breathe(CompartmentAtmosphere.VACUUM, 4, TUNING));
    }

    @Test
    @DisplayName("nobody breathing changes nothing, and a negative headcount is refused")
    void zeroAndNegativeBreathers() {
        CompartmentAtmosphere room = TUNING.nominalAtmosphere(ROOM);
        assertSame(room, CrewRespiration.breathe(room, 0, TUNING));
        assertThrows(IllegalArgumentException.class,
                () -> CrewRespiration.breathe(room, -1, TUNING));
    }

    @Test
    @DisplayName("one powered life-support unit out-supplies a crew of a dozen with the defaults")
    void lifeSupportOutpacesBreathing() {
        // ADR-0034 D3's oxygen rate is per standard unit per tick; a person draws about 6% of it.
        double perPerson = CrewRespiration.oxygenMolesPerTick(TUNING);
        assertTrue(TUNING.lifeSupportOxygenRate() > 12 * perPerson,
                "life support " + TUNING.lifeSupportOxygenRate() + " vs breathing " + perPerson);
        // And the scrubber removes the inert gas breathing makes at least as fast.
        assertTrue(TUNING.lifeSupportScrubRate() > 12 * perPerson);
    }

    @Test
    @DisplayName("a tuning whose nominal mix is already unbreathable has no endurance to burn")
    void unbreathableNominalHasNoRate() {
        AtmosphereTuning hypoxic = new AtmosphereTuning(
                TUNING.gasConstant(), TUNING.temperatureKelvin(), 50_000.0, 0.2,
                TUNING.doorConductance(), TUNING.ventConductance(), TUNING.breachConductance(),
                TUNING.stabilityFactor(), TUNING.equilibriumPressurePascals(),
                TUNING.conservationTolerance(), TUNING.lifeSupportOxygenRate(),
                TUNING.lifeSupportInertRate(), TUNING.lifeSupportScrubRate(),
                TUNING.lifeSupportWatts());
        assertEquals(0.0, CrewRespiration.oxygenMolesPerTick(hypoxic));
        CompartmentAtmosphere room = hypoxic.nominalAtmosphere(ROOM);
        assertSame(room, CrewRespiration.breathe(room, 2, hypoxic));
    }

    private static boolean breathable(CompartmentAtmosphere room) {
        return Breathability.isBreathable(room.pressurePascals(ROOM, TUNING), room.oxygenFraction());
    }
}

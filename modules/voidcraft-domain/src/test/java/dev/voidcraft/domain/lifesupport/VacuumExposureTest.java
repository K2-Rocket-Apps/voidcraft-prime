package dev.voidcraft.domain.lifesupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** ADR-0107: what a player breathes, what a sealed suit's tank buys them, and what vacuum costs. */
class VacuumExposureTest {

    @Nested
    @DisplayName("breathability")
    class Breathable {

        @Test
        @DisplayName("sea-level air is breathable and vacuum is not")
        void seaLevelAndVacuum() {
            assertTrue(Breathability.isBreathable(101_325.0, 0.2095));
            assertFalse(Breathability.isBreathable(0.0, 0.0));
        }

        @Test
        @DisplayName("the line is oxygen partial pressure, 16 kPa, not total pressure")
        void partialPressureLine() {
            assertTrue(Breathability.isBreathable(16_000.0, 1.0));
            assertFalse(Breathability.isBreathable(15_999.0, 1.0));
            // A room at full pressure that is all inert gas kills, which is what ADR-0034 kept two
            // species for.
            assertFalse(Breathability.isBreathable(101_325.0, 0.0));
            // A room vented to 70% of sea level at Earth's mix is under the line.
            assertFalse(Breathability.isBreathable(0.70 * 101_325.0, 0.2095));
            assertTrue(Breathability.isBreathable(0.80 * 101_325.0, 0.2095));
        }

        @Test
        @DisplayName("a value that is not a number is not breathable")
        void notANumber() {
            assertFalse(Breathability.isBreathable(Double.NaN, 0.2095));
            assertFalse(Breathability.isBreathable(101_325.0, Double.NaN));
        }
    }

    @Nested
    @DisplayName("exposure")
    class Exposure {

        @Test
        @DisplayName("breathable air hurts nobody and resets exposure")
        void breathableIsSafe() {
            VacuumExposure.Step step = VacuumExposure.step(true, false, VacuumExposure.NO_TANK, 57);
            assertFalse(step.damage());
            assertEquals(0, step.exposedTicks());
        }

        @Test
        @DisplayName("unsuited in vacuum: hurt on the first tick, then once a second")
        void unsuitedIsHurtAtOnce() {
            int exposed = 0;
            int hits = 0;
            for (int tick = 0; tick < 3 * 20; tick++) {
                VacuumExposure.Step step = VacuumExposure.step(false, false, VacuumExposure.NO_TANK, exposed);
                if (step.damage()) {
                    hits++;
                    assertEquals(0, exposed % VacuumExposure.DAMAGE_INTERVAL_TICKS);
                }
                exposed = step.exposedTicks();
            }
            assertEquals(3, hits, "ticks 0, 20 and 40");
            assertTrue(VacuumExposure.step(false, false, VacuumExposure.NO_TANK, 0).damage());
        }

        @Test
        @DisplayName("three hits kill a full-health player: 'instant-ish'")
        void threeHitsKill() {
            assertTrue(3 * VacuumExposure.DAMAGE >= 20.0f);
            assertTrue(2 * VacuumExposure.DAMAGE < 20.0f, "not literally instant: two hits leave them alive");
        }

        @Test
        @DisplayName("a sealed suit with air drains one tick of air a tick and takes no damage")
        void sealedSuitDrains() {
            VacuumExposure.Step step = VacuumExposure.step(false, true, 100, 0);
            assertFalse(step.damage());
            assertEquals(99, step.tankTicks());
            assertEquals(0, step.exposedTicks());
        }

        @Test
        @DisplayName("a full tank lasts five minutes of vacuum, then the suit is no protection")
        void tankRunsOut() {
            int tank = VacuumExposure.TANK_CAPACITY_TICKS;
            int exposed = 0;
            int safeTicks = 0;
            while (true) {
                VacuumExposure.Step step = VacuumExposure.step(false, true, tank, exposed);
                if (step.damage()) {
                    break;
                }
                safeTicks++;
                tank = step.tankTicks();
                exposed = step.exposedTicks();
            }
            assertEquals(5 * 60 * 20, safeTicks);
            assertEquals(0, tank);
        }

        @Test
        @DisplayName("an empty tank refills to full in fifteen seconds of breathable air, while sealed")
        void tankRefills() {
            int tank = 0;
            int ticks = 0;
            while (tank < VacuumExposure.TANK_CAPACITY_TICKS) {
                tank = VacuumExposure.step(true, true, tank, 0).tankTicks();
                ticks++;
            }
            assertEquals(15 * 20, ticks);
            assertEquals(VacuumExposure.TANK_CAPACITY_TICKS, tank, "refill does not overshoot");
        }

        @Test
        @DisplayName("an unsealed suit neither protects nor drains, but its tank still refills in air")
        void unsealedSuit() {
            VacuumExposure.Step inVacuum = VacuumExposure.step(false, false, 1000, 0);
            assertTrue(inVacuum.damage());
            assertEquals(1000, inVacuum.tankTicks(), "a tank that is not sealed to a helmet is not breathed");
            assertEquals(1020, VacuumExposure.step(true, false, 1000, 0).tankTicks());
        }

        @Test
        @DisplayName("a tank level outside [0, capacity] is refused, as is negative exposure")
        void rangeChecks() {
            assertThrows(IllegalArgumentException.class,
                    () -> VacuumExposure.step(false, true, VacuumExposure.TANK_CAPACITY_TICKS + 1, 0));
            assertThrows(IllegalArgumentException.class, () -> VacuumExposure.step(false, true, -2, 0));
            assertThrows(IllegalArgumentException.class, () -> VacuumExposure.step(false, true, 0, -1));
        }

        @Test
        @DisplayName("the HUD's air bubbles show the tank, and show empty when there is nothing to breathe")
        void airBubbles() {
            assertEquals(300, VacuumExposure.airSupply(VacuumExposure.TANK_CAPACITY_TICKS, 300));
            assertEquals(150, VacuumExposure.airSupply(VacuumExposure.TANK_CAPACITY_TICKS / 2, 300));
            assertEquals(0, VacuumExposure.airSupply(0, 300));
            assertEquals(0, VacuumExposure.airSupply(VacuumExposure.NO_TANK, 300));
        }
    }
}

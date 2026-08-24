package dev.voidcraft.model.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CompartmentAtmosphereTest {

    private static final AtmosphereTuning TUNING = AtmosphereTuning.defaults();

    @Test
    @DisplayName("ADR-0034 D1: one cubic metre of sea-level air is 41.57 mol, 20.95 % oxygen")
    void nominalAtmosphereMatchesTheIdealGasLaw() {
        CompartmentAtmosphere air = TUNING.nominalAtmosphere(1);
        assertEquals(41.57, air.totalMoles(), 0.01);
        assertEquals(0.2095, air.oxygenFraction(), 1e-9);
        assertEquals(101_325.0, air.pressurePascals(1, TUNING), 1e-6);
    }

    @Test
    @DisplayName("pressure scales with amount and inversely with volume")
    void pressureFollowsTheGasLaw() {
        CompartmentAtmosphere air = TUNING.nominalAtmosphere(1);
        assertEquals(
                101_325.0 / 4.0, air.pressurePascals(4, TUNING), 1e-6, "same gas in four cells");
        CompartmentAtmosphere doubled = air.plus(air.oxygenMoles(), air.inertMoles());
        assertEquals(
                2.0 * 101_325.0, doubled.pressurePascals(1, TUNING), 1e-6, "twice the gas");
    }

    @Test
    @DisplayName("a nominal fill of n cells holds n times the gas of one cell")
    void nominalFillIsExtensive() {
        CompartmentAtmosphere one = TUNING.nominalAtmosphere(1);
        CompartmentAtmosphere twelve = TUNING.nominalAtmosphere(12);
        assertEquals(12.0 * one.totalMoles(), twelve.totalMoles(), 1e-9);
        assertEquals(
                one.pressurePascals(1, TUNING),
                twelve.pressurePascals(12, TUNING),
                1e-6,
                "a bigger room at the same fill is at the same pressure");
    }

    @Test
    @DisplayName("vacuum is zero moles, zero pressure, and a zero oxygen fraction")
    void vacuumIsWellDefined() {
        assertEquals(0.0, CompartmentAtmosphere.VACUUM.totalMoles());
        assertEquals(0.0, CompartmentAtmosphere.VACUUM.pressurePascals(9, TUNING));
        assertEquals(0.0, CompartmentAtmosphere.VACUUM.oxygenFraction(),
                "an empty room has no oxygen fraction rather than a division by zero");
        assertTrue(CompartmentAtmosphere.VACUUM.isEmpty());
        assertFalse(TUNING.nominalAtmosphere(1).isEmpty());
    }

    @Test
    @DisplayName("removing a share takes it proportionally from both species")
    void withdrawKeepsComposition() {
        CompartmentAtmosphere air = TUNING.nominalAtmosphere(10);
        CompartmentAtmosphere left = air.withdraw(air.totalMoles() / 4.0);
        assertEquals(0.75 * air.totalMoles(), left.totalMoles(), 1e-9);
        assertEquals(air.oxygenFraction(), left.oxygenFraction(), 1e-12,
                "a withdrawal does not change what the room is made of");
    }

    @Test
    @DisplayName("withdrawing everything, or more, leaves exactly vacuum rather than a negative")
    void withdrawSaturatesAtVacuum() {
        CompartmentAtmosphere air = TUNING.nominalAtmosphere(3);
        assertEquals(CompartmentAtmosphere.VACUUM, air.withdraw(air.totalMoles()));
        assertEquals(CompartmentAtmosphere.VACUUM, air.withdraw(air.totalMoles() * 2.0));
        assertSame(CompartmentAtmosphere.VACUUM, CompartmentAtmosphere.VACUUM.withdraw(5.0));
    }

    @Test
    @DisplayName("a withdrawal of zero, and an addition of zero, return the same instance")
    void zeroChangeIsIdentity() {
        CompartmentAtmosphere air = TUNING.nominalAtmosphere(2);
        assertSame(air, air.withdraw(0.0));
        assertSame(air, air.plus(0.0, 0.0));
    }

    @Test
    @DisplayName("negative, infinite, and NaN amounts are refused rather than stored")
    void invalidAmountsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new CompartmentAtmosphere(-1.0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> new CompartmentAtmosphere(0.0, -1.0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new CompartmentAtmosphere(Double.NaN, 0.0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new CompartmentAtmosphere(Double.POSITIVE_INFINITY, 0.0));
        assertThrows(IllegalArgumentException.class, () -> new CompartmentAtmosphere(0.0, -0.0));
    }

    @Test
    @DisplayName("plus refuses a negative addend; removal goes through withdraw")
    void plusRefusesNegativeAddends() {
        CompartmentAtmosphere air = TUNING.nominalAtmosphere(1);
        assertThrows(IllegalArgumentException.class, () -> air.plus(-1.0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> air.plus(0.0, -1.0));
        assertThrows(IllegalArgumentException.class, () -> air.withdraw(-1.0));
        assertThrows(IllegalArgumentException.class, () -> air.withdraw(Double.NaN));
    }

    @Test
    @DisplayName("pressure refuses a non-positive volume: a compartment always has cells")
    void pressureRefusesEmptyVolume() {
        CompartmentAtmosphere air = TUNING.nominalAtmosphere(1);
        assertThrows(IllegalArgumentException.class, () -> air.pressurePascals(0, TUNING));
        assertThrows(IllegalArgumentException.class, () -> air.pressurePascals(-4, TUNING));
    }

    @Test
    @DisplayName("scrubbing removes inert gas only, and saturates at zero")
    void scrubRemovesInertOnly() {
        CompartmentAtmosphere air = TUNING.nominalAtmosphere(1);
        CompartmentAtmosphere scrubbed = air.withdrawInert(1.0);
        assertEquals(air.oxygenMoles(), scrubbed.oxygenMoles(), 1e-12);
        assertEquals(air.inertMoles() - 1.0, scrubbed.inertMoles(), 1e-12);
        assertEquals(0.0, air.withdrawInert(1e9).inertMoles(),
                "scrubbing more inert gas than exists stops at zero");
        assertEquals(air.oxygenMoles(), air.withdrawInert(1e9).oxygenMoles(), 1e-12);
    }
}

package dev.voidcraft.model.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipEnvironmentBookTest {

    private final EnvironmentTuning tuning = EnvironmentTuning.defaults();

    @Test
    @DisplayName("the budget rotates through a fleet instead of always sampling the lowest keys")
    void rotates() {
        ShipEnvironmentBook book = new ShipEnvironmentBook();
        List<ShipKey> fleet = List.of(new ShipKey(1), new ShipKey(2), new ShipKey(3), new ShipKey(4));
        EnvironmentTuning budget = EnvironmentTuningParser.parse(java.util.Map.of("ships_per_tick", "2"));
        assertEquals(List.of(new ShipKey(1), new ShipKey(2)), book.due(fleet, 0, budget));
        book.sample(new ShipKey(1), 0, StellarExposure.NONE, EnvironmentProtection.NONE, tuning);
        book.sample(new ShipKey(2), 0, StellarExposure.NONE, EnvironmentProtection.NONE, tuning);
        assertEquals(List.of(new ShipKey(3), new ShipKey(4)), book.due(fleet, 0, budget));
    }

    @Test
    @DisplayName("a ship sampled every second reaches the same hull as one long step")
    void elapsedTimeIsAnalytic() {
        ShipEnvironmentBook paced = new ShipEnvironmentBook();
        ShipKey ship = new ShipKey(7);
        StellarExposure mercury = new StellarExposure(6.7, 1_000, java.util.Optional.of(
                new dev.voidcraft.model.celestial.CelestialKey("voidcraft", "sol")), 57_909_050_000.0);
        EnvironmentTick last = null;
        int interval = tuning.sampleIntervalTicks();
        for (int tick = interval; tick <= 20 * interval; tick += interval) {
            last = paced.sample(ship, tick, mercury, EnvironmentProtection.NONE, tuning);
        }
        ShipThermalState direct = ShipThermalMath.advance(
                ShipThermalState.comfortable(tuning), 6.7, 0, 20.0, tuning);
        assertEquals(direct.hullCelsius(), last.thermal().hullCelsius(), 0.05);
        assertEquals(ThermalBand.WARM, last.hullBand());
        for (int tick = 21 * interval; tick <= 120 * interval; tick += interval) {
            last = paced.sample(ship, tick, mercury, EnvironmentProtection.NONE, tuning);
        }
        assertEquals(ThermalBand.WARNING, last.hullBand());
    }

    @Test
    @DisplayName("a save round-trips and a newer version is refused")
    void codec() {
        ShipKey ship = new ShipKey(11);
        ShipThermalState thermal = ShipThermalState.atCelsius(80.5, 40.25);
        CrewDoseState dose = new CrewDoseState(123_456L);
        byte[] bytes = EnvironmentStateCodec.encode(ship, thermal, dose);
        EnvironmentStateCodec.Snapshot decoded = EnvironmentStateCodec.decode(bytes);
        assertEquals(ship, decoded.ship());
        assertEquals(thermal, decoded.thermal());
        assertEquals(dose, decoded.dose());
        byte[] newer = bytes.clone();
        newer[0] = 2;
        assertThrows(IllegalArgumentException.class, () -> EnvironmentStateCodec.decode(newer));
    }

    @Test
    @DisplayName("a restored ship integrates one interval on her first sample, not the age of the world")
    void restoredShipDoesNotIntegrateTheWorldAge() {
        ShipEnvironmentBook book = new ShipEnvironmentBook();
        ShipKey ship = new ShipKey(21);
        book.restore(ship, ShipThermalState.atCelsius(30.0, 25.0), new CrewDoseState(100L), 0L);
        StellarExposure close = new StellarExposure(99.0, 1_000, java.util.Optional.empty(), 0.0);
        EnvironmentTick first = book.sample(ship, 5_000_000L, close, EnvironmentProtection.NONE, tuning);
        ShipThermalState oneInterval = ShipThermalMath.advance(ShipThermalState.atCelsius(30.0, 25.0), 99.0, 0,
                tuning.sampleIntervalTicks() / 20.0, tuning);
        assertEquals(oneInterval.hullCelsius(), first.thermal().hullCelsius(), 0.001);
        double rate = CrewDoseMath.rateNanoGrayPerSecond(99.0, 1_000, 0, tuning.hullAttenuationPermille(), tuning);
        assertEquals(100L + Math.round(rate), first.dose().accumulatedNanoGray());
    }

    @Test
    @DisplayName("leaving the star sheds the stored heat")
    void sheds() {
        ShipEnvironmentBook book = new ShipEnvironmentBook();
        ShipKey ship = new ShipKey(9);
        book.sample(ship, 0, new StellarExposure(20.0, 1_000, java.util.Optional.empty(), 0.0),
                EnvironmentProtection.NONE, tuning);
        EnvironmentTick cooled = book.sample(ship, 20_000, StellarExposure.NONE, EnvironmentProtection.NONE, tuning);
        assertEquals(tuning.comfortCelsius(), cooled.thermal().hullCelsius(), 0.2);
        assertEquals(ThermalBand.NOMINAL, cooled.hullBand());
    }
}

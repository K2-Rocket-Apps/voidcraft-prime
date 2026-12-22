package dev.voidcraft.model.environment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EnvironmentReadoutTest {

    private final EnvironmentTuning tuning = EnvironmentTuning.defaults();

    private EnvironmentReadout sample(double solar, EnvironmentProtection protection,
            Optional<ShelterStatus> shelter) {
        ShipEnvironmentBook book = new ShipEnvironmentBook();
        ShipKey ship = new ShipKey(1);
        book.restore(ship, ShipThermalState.atCelsius(110.0, 60.0), new CrewDoseState(1_000L), 0L);
        book.sample(ship, 20L, new StellarExposure(solar, 1_000, Optional.empty(), 0.0, shelter), protection,
                tuning);
        return EnvironmentReadout.of(book.reading(ship).orElseThrow(), tuning);
    }

    @Test
    @DisplayName("one readout carries external and crew radiation, temperatures, block, bands and shelter")
    void fields() {
        EnvironmentReadout readout = sample(50.0, new EnvironmentProtection(500, 700), Optional.empty());
        assertEquals(1_000.0, readout.externalNanoGrayPerSecond(), 1.0e-9);
        assertEquals(180.0, readout.crewNanoGrayPerSecond(), 1.0e-9);
        assertTrue(readout.irradiating());
        assertEquals(500, readout.thermalBlockPermille());
        assertEquals(ThermalBand.STRAIN, readout.hullBand());
        assertEquals(50.0, readout.unshelteredSolar(), 1.0e-9);
        assertFalse(readout.shelter().isPresent());
    }

    @Test
    @DisplayName("the console words round-trip and stay inside a vanilla menu short")
    void words() {
        EnvironmentReadout readout = sample(5_000.0, EnvironmentProtection.NONE,
                Optional.of(new ShelterStatus("a:b", "B", ShelterKind.FIELD, 750, 90_000.0)));
        int[] words = readout.words();
        assertEquals(EnvironmentReadout.WORDS, words.length);
        for (int word : words) {
            assertTrue(word >= 0 && word <= Short.MAX_VALUE, "word " + word);
        }
        assertEquals(1, words[EnvironmentReadout.WORD_PRESENT]);
        assertEquals(750, words[EnvironmentReadout.WORD_SHELTER_PERMILLE]);
        assertEquals(readout.hullBand().ordinal(), words[EnvironmentReadout.WORD_HULL_BAND]);
        assertArrayEquals(new int[EnvironmentReadout.WORDS], EnvironmentReadout.absentWords());
    }

    @Test
    @DisplayName("a flare is warned on the bridge and shown with its countdown")
    void flareWarning() {
        ShipEnvironmentBook book = new ShipEnvironmentBook();
        ShipKey ship = new ShipKey(2);
        var context = new ExposureContext(0.0, Optional.of(new FlareStatus(
                new dev.voidcraft.model.celestial.CelestialKey("voidcraft", "sol"), FlareStatus.Stage.WARNING, 600L,
                1_000, 1_000)), 250, 1.0, 0.0, 0.0, java.util.OptionalDouble.empty());
        book.sample(ship, 20L, new StellarExposure(1.0, 1_000, Optional.empty(), 0.0, Optional.empty(), context),
                EnvironmentProtection.NONE, tuning);
        EnvironmentReadout readout = EnvironmentReadout.of(book.reading(ship).orElseThrow(), tuning);
        assertEquals(Optional.of(EnvironmentReadout.Severity.CAUTION), readout.flareSeverity());
        assertEquals(250, readout.shadowPermille());
        int[] words = readout.words();
        assertEquals(1, words[EnvironmentReadout.WORD_FLARE]);
        assertEquals(30, words[EnvironmentReadout.WORD_FLARE_SECONDS]);
        assertEquals(250, words[EnvironmentReadout.WORD_SHADOW_PERMILLE]);
    }

    @Test
    @DisplayName("warnings follow the bands, and radiation warns only while the crew is being irradiated")
    void warnings() {
        EnvironmentReadout hot = sample(50.0, EnvironmentProtection.NONE, Optional.empty());
        assertEquals(Optional.of(EnvironmentReadout.Severity.WARNING), hot.heatSeverity());
        assertEquals(Optional.of(EnvironmentReadout.Severity.CAUTION), hot.radiationSeverity());
        EnvironmentReadout calm = sample(1.0, EnvironmentProtection.NONE, Optional.empty());
        assertEquals(Optional.of(EnvironmentReadout.Severity.WARNING), calm.heatSeverity(), "still hot hull");
        assertEquals(Optional.empty(), calm.radiationSeverity());
        EnvironmentReadout acute = sample(500.0, EnvironmentProtection.NONE, Optional.empty());
        assertEquals(Optional.of(EnvironmentReadout.Severity.CRITICAL), acute.radiationSeverity());
    }
}

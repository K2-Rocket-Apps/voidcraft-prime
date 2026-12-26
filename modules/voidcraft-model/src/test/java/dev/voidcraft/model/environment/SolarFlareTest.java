package dev.voidcraft.model.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ENV-F1: a flare is a bounded multiplier on a star, warned before it peaks, and deterministic from the clock. */
class SolarFlareTest {

    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");
    private final SolarFlare flare = new SolarFlare(SOL, 10_000, 9_000, 400, 600, 1_500, 4_000);

    @Test
    @DisplayName("quiet, then a warning, then a flare that rises to its peak and dies away")
    void schedule() {
        // (tick + 9000) mod 10000 == 0 at tick 1000: the flare starts there.
        assertEquals(Optional.empty(), flare.at(100));
        FlareStatus warned = flare.at(700).orElseThrow();
        assertEquals(FlareStatus.Stage.WARNING, warned.stage());
        assertEquals(300, warned.ticksRemaining());
        assertEquals(1_000, warned.luminosityPermille());
        FlareStatus peak = flare.at(1_300).orElseThrow();
        assertEquals(FlareStatus.Stage.ACTIVE, peak.stage());
        assertEquals(1_500, peak.luminosityPermille());
        assertEquals(4_000, peak.radiationPermille());
        assertEquals(300, peak.ticksRemaining());
        assertTrue(flare.at(1_030).orElseThrow().radiationPermille() < 2_000, "it rises");
        assertEquals(Optional.empty(), flare.at(1_600));
        assertEquals(peak, flare.at(11_300).orElseThrow(), "the same clock gives the same flare after a restart");
    }
}

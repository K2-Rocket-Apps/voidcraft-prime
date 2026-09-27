package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.time.SimulationClock;
import dev.voidcraft.application.time.SimulationTimescale;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0059: what {@code /voidcraftdev timescale} answers, and what it changes. */
class DevTimescaleTest {

    private final SimulationClock clock = new SimulationClock();

    @Test
    @DisplayName("query, set, reset and the ratio line")
    void replies() {
        assertEquals(List.of("Voidcraft simulation timescale: 1.0x"), DevTimescale.query(clock));

        List<String> set = DevTimescale.set(clock, "0.25");
        assertEquals("Voidcraft simulation timescale: 0.25x (was 1.0x)", set.get(0));
        assertTrue(set.get(1).startsWith("Voidcraft systems step on 1 in 4 server ticks."), set.get(1));
        assertTrue(set.get(1).contains("Valkyrien Skies hull motion run at normal speed"), set.get(1));
        assertEquals(250, clock.scale().thousandths());
        assertEquals("Voidcraft simulation timescale: 0.25x", DevTimescale.query(clock).get(0));

        assertTrue(DevTimescale.set(clock, "0.3").get(1).startsWith("Voidcraft systems step on 3 in 10"));
        assertEquals(List.of("Voidcraft simulation timescale: 1.0x (was 0.3x)"), DevTimescale.reset(clock));
        assertEquals(SimulationTimescale.NORMAL, clock.scale());

        DevTimescale.set(clock, "0.5");
        assertEquals(List.of("Voidcraft simulation timescale: 1.0x (was 0.5x)"), DevTimescale.set(clock, "1"));
        assertEquals(List.of("Voidcraft simulation timescale: 1.0x"), DevTimescale.set(clock, "1.0"),
                "setting the scale in force changes nothing and says so without a 'was'");
    }

    @Test
    @DisplayName("an invalid value is refused with the reason and leaves the clock alone")
    void refusals() {
        DevTimescale.set(clock, "0.5");
        for (String invalid : List.of("0.05", "2", "fast", "0.1234", "")) {
            DevCommandException refused =
                    assertThrows(DevCommandException.class, () -> DevTimescale.set(clock, invalid));
            assertTrue(refused.getMessage().contains("timescale"), refused.getMessage());
            assertEquals(500, clock.scale().thousandths(), invalid + " must change nothing");
        }
    }
}

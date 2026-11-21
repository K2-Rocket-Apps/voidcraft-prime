package dev.voidcraft.client.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.PlanetRegion;
import dev.voidcraft.model.planet.PlanetTransition.Intent;
import dev.voidcraft.model.planet.PlanetTransition.Phase;
import dev.voidcraft.model.planet.PlanetTransition.Progress;
import dev.voidcraft.model.planet.PlanetTransition.Refusal;
import org.junit.jupiter.api.Test;

/** Issue #41, ADR-0169 D7: the client's presentation is bounded, read only and never ahead of the server. */
class PlanetTransitionViewTest {
    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private static final long S = 1_000_000_000L;

    private static Progress at(long request, Phase phase) {
        return new Progress(request, EARTH, Intent.ENTER_ORBIT, phase, phase == Phase.REFUSED ? Refusal.CREW
                : Refusal.NONE, phase == Phase.QUEUED ? 2 : 0, 4, 10, PlanetRegion.SPACE, "detail");
    }

    @Test
    void aLiveRecordGoesStaleATerminalOneFadesAndAnOlderRequestNeverReplacesANewer() {
        PlanetTransitionView view = new PlanetTransitionView();
        assertTrue(view.shown(0).isEmpty());
        view.accept(at(5, Phase.PREPARING), 0);
        assertEquals(Phase.PREPARING, view.shown(10 * S).orElseThrow().phase());
        assertTrue(view.shown(PlanetTransitionView.STALE_NANOS + 1).isEmpty());
        view.accept(at(5, Phase.CROSSING), 100 * S);
        assertTrue(view.crossing(100 * S));
        view.accept(at(4, Phase.REFUSED), 101 * S);
        assertEquals(Phase.CROSSING, view.shown(101 * S).orElseThrow().phase());
        view.accept(at(5, Phase.ARRIVED), 102 * S);
        assertFalse(view.crossing(102 * S));
        assertEquals(Phase.ARRIVED, view.shown(102 * S + PlanetTransitionView.TERMINAL_NANOS).orElseThrow().phase());
        assertTrue(view.shown(102 * S + PlanetTransitionView.TERMINAL_NANOS + 1).isEmpty());
        view.accept(at(6, Phase.QUEUED), 200 * S);
        view.invalidate();
        assertTrue(view.shown(200 * S).isEmpty());
    }

    @Test
    void theLinesSayWhatTheServerSaid() {
        assertEquals("Orbital insertion: Earth - waiting, #2 in line",
                PlanetTransitionView.headline(at(1, Phase.QUEUED)));
        assertEquals("Orbital insertion: Earth - refused: " + Refusal.CREW.text(),
                PlanetTransitionView.headline(at(1, Phase.REFUSED)));
        assertEquals("In Earth's upper orbit", PlanetTransitionView.headline(at(1, Phase.ARRIVED)));
        assertEquals("detail (40%)", PlanetTransitionView.detail(at(1, Phase.PREPARING)));
        for (Phase phase : Phase.values()) {
            assertFalse(PlanetTransitionView.headline(at(1, phase)).isBlank());
        }
    }
}

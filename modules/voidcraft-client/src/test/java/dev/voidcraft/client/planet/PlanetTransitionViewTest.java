package dev.voidcraft.client.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.PlanetRegion;
import dev.voidcraft.model.planet.PlanetTransition.Approach;
import dev.voidcraft.model.planet.PlanetTransition.ApproachStatus;
import dev.voidcraft.model.planet.PlanetTransition.Intent;
import dev.voidcraft.model.planet.PlanetTransition.Phase;
import dev.voidcraft.model.planet.PlanetTransition.Progress;
import dev.voidcraft.model.planet.PlanetTransition.Refusal;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Issue #41, ADR-0170 D7: the client's presentation is bounded, read only and never ahead of the server. */
class PlanetTransitionViewTest {
    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private static final long S = 1_000_000_000L;

    private static Progress at(long request, Phase phase) {
        return new Progress(request, EARTH, Intent.ENTER_ORBIT, phase, phase == Phase.REFUSED ? Refusal.CREW
                : Refusal.NONE, phase == Phase.QUEUED ? 2 : 0, 4, 10, PlanetRegion.SPACE, "detail",
                phase == Phase.APPROACHING ? Optional.of(FLYING) : Optional.empty());
    }

    private static final Approach FLYING = new Approach(ApproachStatus.INTERCEPTING, 12_345, 98, 783, 125, 1.25);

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
        assertEquals("Orbit entry: Earth - waiting, #2 in line",
                PlanetTransitionView.headline(at(1, Phase.QUEUED)));
        assertEquals("Orbit entry: Earth - refused: " + Refusal.CREW.text(),
                PlanetTransitionView.headline(at(1, Phase.REFUSED)));
        assertEquals("In Earth's upper orbit", PlanetTransitionView.headline(at(1, Phase.ARRIVED)));
        assertEquals("detail (40%)", PlanetTransitionView.detail(at(1, Phase.PREPARING)));
        for (Phase phase : Phase.values()) {
            assertFalse(PlanetTransitionView.headline(at(1, phase)).isBlank());
        }
        // ADR-0181: the interception's numbers, as the Helm and the HUD draw them, and none for any other phase.
        Progress flying = at(1, Phase.APPROACHING);
        assertTrue(PlanetTransitionView.headline(flying).startsWith("Orbit entry: Earth"));
        String telemetry = PlanetTransitionView.telemetry(flying).orElseThrow();
        assertTrue(telemetry.contains("12 km") && telemetry.contains("closing 98 m/s")
                && telemetry.contains("rel 783 m/s") && telemetry.contains("ETA 2:05"), telemetry);
        assertTrue(PlanetTransitionView.telemetry(at(1, Phase.QUEUED)).isEmpty());
    }
}

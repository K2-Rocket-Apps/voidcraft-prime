package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #163's sixth acceptance criterion, as a check rather than a claim: the lock indicator is
 * <b>one</b> implementation with <b>two</b> callers — the in-world corner HUD and the Tactical
 * console — and every lock either draws reads the seat's one published tracker.
 *
 * <p>Nothing else in the suite can catch the failure this exists for. A future surface that wants
 * a lock row and copies {@code LockIndicator}'s twenty lines of ring and meter drawing instead of
 * calling it would compile, would look right in a screenshot, and would drift the moment either
 * copy was tuned — which is exactly how "used by both from one implementation" quietly stops
 * being true. So the callers are enumerated, and a new one has to be added here deliberately.
 *
 * <p>Reading the source is the only way to see this: {@code GuiGraphics} cannot be constructed
 * outside a live client, so neither call site can be executed here.
 */
class LockIndicatorConsumersTest {

    private static final String CLIENT_SOURCES =
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client";

    /** The one drawing call, and the files allowed to make it. */
    private static final String DRAW_CALL = "LockIndicator.render(";

    private static final Set<String> EXPECTED_DRAWERS = Set.of(
            "sensor/ScienceHud.java",
            "bridge/TacticalConsoleSurface.java");

    /** Issue #164: the ring alone, for a surface that marks a lock where its contact is. */
    private static final String RING_CALL = "LockIndicator.renderRing(";

    private static final Set<String> EXPECTED_RING_DRAWERS =
            Set.of("sensor/ContactPlotSurface.java", "hud/GuiOverlaySurface.java");

    /** Where a surface gets the seat's locks from, and the files allowed to ask. */
    private static final String TRACKER_CALL = "ScienceClientState.locks()";

    private static final Set<String> EXPECTED_READERS = Set.of(
            "sensor/ScienceHud.java",
            "bridge/TacticalConsoleScreen.java",
            // ADR-0131: the seated pilot's screen HUD (Amendment 1) and hologram rig read the same published tracker.
            "seat/holo/SeatScreenHud.java",
            "seat/holo/SeatHoloRenderer.java",
            // ADR-0135 Amendment 3: the holographic Tactical console, and the frame the HUD's miniature holotank and
            // the Science console's target card gather (Issue #505), read the same published tracker.
            "bridge/TacticalHoloScreen.java",
            "bridge/ClientHoloFrame.java",
            // The canopy's target reticle closes its rings by the same tracker's eased progress.
            "seat/holo/CockpitTargeting.java");

    @Test
    @DisplayName("exactly two surfaces draw a lock row, and both do it by calling the one indicator")
    void bothSurfacesCallTheOneIndicator() throws IOException {
        assertEquals(EXPECTED_DRAWERS, callersOf(DRAW_CALL),
                "a lock row is drawn by LockIndicator.render and by nothing else; a new caller belongs"
                        + " in EXPECTED_DRAWERS, a new copy of the drawing code belongs nowhere");
    }

    @Test
    @DisplayName("both surfaces read the one published tracker, so they cannot disagree about a lock")
    void bothSurfacesReadTheOneTracker() throws IOException {
        assertEquals(EXPECTED_READERS, callersOf(TRACKER_CALL),
                "the HUD and the Tactical console read ScienceClientState.locks(); a surface with its"
                        + " own tracker would show a different lock from the one beside it");
    }

    @Test
    @DisplayName("the console reaches the indicator through the shared component, not around it")
    void theConsoleDoesNotReimplementTheIndicator() throws IOException {
        String panel = Files.readString(repositoryRoot().resolve(CLIENT_SOURCES + "/bridge/TacticalConsolePanel.java"));
        // The panel decides what fits and where; the ring, the meter, the words and the colours are
        // the indicator's, and a panel that started drawing them itself would need these types.
        for (String reimplementation : List.of("LockArc.", "LockPalette.", "graphics.fill(")) {
            assertTrue(!panel.contains(reimplementation),
                    "TacticalConsolePanel names " + reimplementation + ", which is the indicator's own work");
        }
        assertTrue(panel.contains("surface.lockRow("),
                "the panel draws a lock by asking its surface for the shared indicator's row");
    }

    @Test
    @DisplayName("the tactical plot rings a locked contact with the indicator's own ring, not a copy of it")
    void thePlotReusesTheIndicatorsRing() throws IOException {
        assertEquals(EXPECTED_RING_DRAWERS, callersOf(RING_CALL),
                "a lock ring is drawn by LockIndicator.renderRing, through the plot's surface, and nowhere else");
        String panel = Files.readString(repositoryRoot().resolve(CLIENT_SOURCES + "/sensor/ContactPlotPanel.java"));
        for (String reimplementation : List.of("LockArc.", "LockPalette.", "LockIndicatorLayout.", "graphics.")) {
            assertTrue(!panel.contains(reimplementation),
                    "ContactPlotPanel names " + reimplementation + ", which is the indicator's own work");
        }
        assertTrue(panel.contains("surface.lockRing("),
                "the plot draws a lock by asking its surface for the shared indicator's ring");
    }

    @Test
    @DisplayName("the conformal overlay rings a locked contact with the indicator's own ring, not a copy of it")
    void theOverlayReusesTheIndicatorsRing() throws IOException {
        String panel = Files.readString(repositoryRoot().resolve(CLIENT_SOURCES + "/hud/TacticalOverlayPanel.java"));
        for (String reimplementation : List.of("LockArc.", "LockIndicatorLayout.", "LockMotion.", "graphics.")) {
            assertTrue(!panel.contains(reimplementation),
                    "TacticalOverlayPanel names " + reimplementation + ", which is the indicator's own work");
        }
        assertTrue(panel.contains("surface.lockRing("),
                "the overlay draws a lock by asking its surface for the shared indicator's ring");
    }

    private static Set<String> callersOf(String call) throws IOException {
        Path root = repositoryRoot().resolve(CLIENT_SOURCES);
        Set<String> callers = new TreeSet<>();
        try (Stream<Path> sources = Files.walk(root)) {
            for (Path source : sources.filter(path -> path.toString().endsWith(".java")).toList()) {
                if (Files.readString(source).contains(call)) {
                    callers.add(root.relativize(source).toString().replace('\\', '/'));
                }
            }
        }
        return callers;
    }

    /** The repository root, from the working directory Gradle runs tests in. */
    private static Path repositoryRoot() {
        Path here = Path.of("").toAbsolutePath();
        while (here != null && !Files.exists(here.resolve("settings.gradle"))) {
            here = here.getParent();
        }
        if (here == null) {
            throw new IllegalStateException("could not find the repository root from " + Path.of("").toAbsolutePath());
        }
        return here;
    }
}

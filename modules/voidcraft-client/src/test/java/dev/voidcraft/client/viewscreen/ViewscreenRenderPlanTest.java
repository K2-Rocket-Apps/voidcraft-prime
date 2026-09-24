package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The client must bound exterior render work before allocating a target. */
class ViewscreenRenderPlanTest {

    @Test
    @DisplayName("invalid or culled panels never receive a target lease")
    void skipsUnavailablePanels() {
        ViewscreenRenderPlan plan = ViewscreenRenderPlan.forFrame(3, List.of(
                candidate(1, 8.0, false, ViewscreenSignalState.LIVE),
                candidate(2, 8.0, true, ViewscreenSignalState.NO_SIGNAL),
                candidate(3, 49.0, true, ViewscreenSignalState.LIVE)));

        assertTrue(plan.leases().isEmpty());
    }

    @Test
    @DisplayName("the scheduler retains at most two nearest eligible panels")
    void limitsTargetLeases() {
        ViewscreenRenderPlan plan = ViewscreenRenderPlan.forFrame(0, List.of(
                candidate(3, 14.0, true, ViewscreenSignalState.LIVE),
                candidate(1, 8.0, true, ViewscreenSignalState.LIVE),
                candidate(2, 12.0, true, ViewscreenSignalState.DEGRADED)));

        assertEquals(List.of(1L, 2L), plan.leases().stream()
                .map(ViewscreenRenderPlan.Lease::panelId).toList());
        assertEquals(2, plan.updates().size());
    }

    @Test
    @DisplayName("near panels update every frame while distant panels update once per three")
    void throttlesDistantPanels() {
        var near = candidate(6, 16.0, true, ViewscreenSignalState.LIVE);
        var far = candidate(4, 17.0, true, ViewscreenSignalState.LIVE);

        assertEquals(2, ViewscreenRenderPlan.forFrame(0, List.of(near, far)).updates().size());
        assertEquals(1, ViewscreenRenderPlan.forFrame(1, List.of(near, far)).updates().size());
        assertEquals(1, ViewscreenRenderPlan.forFrame(2, List.of(near, far)).updates().size());
        assertEquals(2, ViewscreenRenderPlan.forFrame(3, List.of(near, far)).updates().size());
        assertTrue(ViewscreenRenderPlan.forFrame(0, List.of(
                candidate(7, 48.1, true, ViewscreenSignalState.LIVE))).leases().isEmpty());
    }

    private static ViewscreenRenderPlan.Candidate candidate(
            long id, double distance, boolean visible, ViewscreenSignalState signal) {
        return new ViewscreenRenderPlan.Candidate(id, distance, visible, signal);
    }
}

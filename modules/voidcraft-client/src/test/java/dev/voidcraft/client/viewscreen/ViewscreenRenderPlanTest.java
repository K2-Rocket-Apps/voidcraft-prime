package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The client must bound exterior render work before allocating a target, and by time (ADR-0083 D1). */
class ViewscreenRenderPlanTest {

    private static final long MS = 1_000_000L;

    @Test
    @DisplayName("invalid or culled panels never receive a target lease")
    void skipsUnavailablePanels() {
        ViewscreenRenderPlan plan = ViewscreenRenderPlan.forFrame(3, 0L, List.of(
                candidate(1, 8.0, false, ViewscreenSignalState.LIVE),
                candidate(2, 8.0, true, ViewscreenSignalState.NO_SIGNAL),
                candidate(3, 49.0, true, ViewscreenSignalState.LIVE)), new ViewscreenPassScheduler());

        assertTrue(plan.leases().isEmpty());
        assertTrue(plan.updates().isEmpty());
    }

    @Test
    @DisplayName("the scheduler retains at most two nearest eligible panels, and renders one of them a frame")
    void limitsTargetLeases() {
        ViewscreenRenderPlan plan = ViewscreenRenderPlan.forFrame(0, 0L, List.of(
                candidate(3, 14.0, true, ViewscreenSignalState.LIVE),
                candidate(1, 8.0, true, ViewscreenSignalState.LIVE),
                candidate(2, 12.0, true, ViewscreenSignalState.DEGRADED)), new ViewscreenPassScheduler());

        assertEquals(List.of(1L, 2L), plan.leases().stream()
                .map(ViewscreenRenderPlan.Lease::panelId).toList());
        assertEquals(1, plan.updates().size(), "one exterior pass a frame, even with two new leases");
        assertEquals(1L, plan.updates().get(0).panelId(), "the nearer new lease first");
    }

    @Test
    @DisplayName("near and distant panels refresh at their rates, one pass a frame, distant ones on every third frame")
    void throttlesByTime() {
        var near = candidate(6, 16.0, true, ViewscreenSignalState.LIVE);
        var far = candidate(4, 17.0, true, ViewscreenSignalState.LIVE);
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        int[] passes = new int[2];
        long frameNanos = 1_000_000_000L / 300L;
        for (long frame = 0; frame < 300; frame++) {
            ViewscreenRenderPlan plan = ViewscreenRenderPlan.forFrame(frame, frame * frameNanos, List.of(near, far),
                    scheduler);
            assertTrue(plan.updates().size() <= 1);
            if (!plan.updates().isEmpty()) {
                int slot = plan.leases().indexOf(plan.updates().get(0));
                if (slot == 1 && passes[1] > 0) {
                    // A new lease's first picture is due at once; every refresh after it waits for a third frame.
                    assertEquals(0L, frame % ViewscreenRenderPlan.DISTANT_FRAME_INTERVAL, "a distant pass on frame "
                            + frame);
                }
                passes[slot]++;
                scheduler.rendered(slot, frame, frame * frameNanos, 1 * MS);
            }
        }
        assertTrue(passes[0] <= ViewscreenPassScheduler.NEAR_HZ + 1, "near passes in a second: " + passes[0]);
        assertTrue(passes[1] <= ViewscreenPassScheduler.DISTANT_HZ + 1, "distant passes in a second: " + passes[1]);
        assertTrue(passes[0] >= 15 && passes[1] >= 6, "and still refreshed: " + passes[0] + ", " + passes[1]);
        assertTrue(ViewscreenRenderPlan.forFrame(0, 0L, List.of(
                candidate(7, 48.1, true, ViewscreenSignalState.LIVE)), scheduler).leases().isEmpty());
    }

    private static ViewscreenRenderPlan.Candidate candidate(
            long id, double distance, boolean visible, ViewscreenSignalState signal) {
        return new ViewscreenRenderPlan.Candidate(id, distance, visible, signal);
    }
}

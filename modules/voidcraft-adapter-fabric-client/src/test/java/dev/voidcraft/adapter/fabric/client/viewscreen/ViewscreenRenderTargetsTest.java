package dev.voidcraft.adapter.fabric.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Candidate collection remains bounded when a dense panel wall exceeds its retained scratch pool. */
class ViewscreenRenderTargetsTest {

    private static final ViewscreenPose POSE = new ViewscreenPose(
            new WorldPoint(0.0, 0.0, 0.0),
            new WorldVector(0.0, 0.0, -1.0),
            new WorldVector(0.0, 1.0, 0.0));

    @Test
    @DisplayName("the 257th current-frame panel replaces the farthest bounded candidate")
    void boundsDenseCandidateCollection() {
        ViewscreenRenderTargets targets = new ViewscreenRenderTargets();
        targets.beginFrame();

        for (long panel = 1L; panel <= 257L; panel++) {
            long id = panel;
            assertDoesNotThrow(() ->
                    targets.submit(id, id, id, ViewscreenSignalState.LIVE, POSE));
        }
    }

    @Test
    void localVisualUsesTheSharedPoolWithoutClaimingAnAuthoritativeSignal() {
        ViewscreenRenderTargets targets = new ViewscreenRenderTargets();
        targets.passesEnabled(false);
        targets.beginFrame();
        targets.submit(1, 1, 1, ViewscreenSignalState.LIVE, POSE);
        targets.submit(2, 2, 2, ViewscreenSignalState.LIVE, POSE);
        targets.submit(3, 3, 0, ViewscreenSignalState.NO_SIGNAL, POSE);
        targets.submitVisual(POSE);
        targets.finishFrame(0);
        assertEquals(3, targets.eligiblePanelCount(), "two physical panels and one local visual, no fake LIVE signal");
        assertEquals(2, targets.activeTargetCount(), "the chair shares the existing two-target pool");
        assertEquals(0, targets.passesThisFrame());
        targets.clearVisual();
        targets.finishFrame(0);
        assertEquals(2, targets.eligiblePanelCount());
        assertEquals(2, targets.activeTargetCount(), "ordinary panels remain eligible after leaving the chair");
    }
}

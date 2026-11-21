package dev.voidcraft.client.tactical.holo;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.model.viewscreen.ViewerSector;
import dev.voidcraft.model.viewscreen.ViewerSectorState;
import dev.voidcraft.model.viewscreen.ViewerStatus;
import dev.voidcraft.model.viewscreen.ViewerView;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.Arrays;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ExteriorViewRulesTest {

    private static Optional<ViewerStatus> status(ViewerSectorState... states) {
        return Optional.of(new ViewerStatus(ViewerView.FWD, false, false, 1, ViewscreenSignalState.LIVE, states));
    }

    private static ViewerSectorState[] all(ViewerSectorState state) {
        ViewerSectorState[] states = new ViewerSectorState[ViewerSector.values().length];
        Arrays.fill(states, state);
        return states;
    }

    @Test
    @DisplayName("a sector may be looked through only while its camera is live or degraded")
    void sectorsFollowTheViewer() {
        for (ViewerSectorState state : ViewerSectorState.values()) {
            boolean works = state == ViewerSectorState.LIVE || state == ViewerSectorState.DEGRADED;
            assertEquals(works, ExteriorViewRules.allowed(status(all(state)), true, ViewerSector.FWD), state.name());
        }
    }

    @Test
    @DisplayName("the chase view needs one working camera, any sector")
    void chaseNeedsOneCamera() {
        ViewerSectorState[] states = all(ViewerSectorState.ABSENT);
        assertFalse(ExteriorViewRules.allowed(status(states), true, null));
        states[ViewerSector.DOWN.ordinal()] = ViewerSectorState.DEGRADED;
        assertTrue(ExteriorViewRules.allowed(status(states), true, null));
        assertFalse(ExteriorViewRules.allowed(status(states), true, ViewerSector.FWD));
        assertTrue(ExteriorViewRules.allowed(status(states), true, ViewerSector.DOWN));
    }

    @Test
    @DisplayName("nothing before the viewer's words arrive, or where this client cannot take a picture")
    void nothingWithoutStatusOrSupport() {
        assertFalse(ExteriorViewRules.allowed(Optional.empty(), true, null));
        assertFalse(ExteriorViewRules.allowed(status(all(ViewerSectorState.LIVE)), false, null));
        assertFalse(ExteriorViewRules.allowed(status(all(ViewerSectorState.LIVE)), false, ViewerSector.UP));
    }

    @Test
    @DisplayName("a hull camera never turns past its gimbal, and keeps the direction it was asked")
    void gimbalHolds() {
        assertArrayEquals(new double[] {10, -5}, ExteriorViewRules.clampGimbal(10, -5, 45), 1e-9);
        double[] held = ExteriorViewRules.clampGimbal(90, 90, 45);
        assertEquals(45, Math.hypot(held[0], held[1]), 1e-9);
        assertEquals(held[0], held[1], 1e-9);
    }

    @Test
    @DisplayName("aiming turns right for a point to the right and down for a point below, as SeatExteriorCamera.look")
    void aimSigns() {
        double[] forward = {0, 0, 1};
        double[] up = {0, 1, 0};
        double[] eye = {0, 0, 0};
        // Looking +Z with up +Y, left is +X (up x forward), so right is -X.
        double[] right = ExteriorViewRules.aim(forward, up, eye, new double[] {-10, 0, 10}, 90);
        assertEquals(45, right[0], 1e-9);
        assertEquals(0, right[1], 1e-9);
        double[] below = ExteriorViewRules.aim(forward, up, eye, new double[] {0, -10, 10}, 90);
        assertEquals(0, below[0], 1e-9);
        assertEquals(45, below[1], 1e-9);
        double[] far = ExteriorViewRules.aim(forward, up, eye, new double[] {-10, 0, -10}, 45);
        assertEquals(45, Math.hypot(far[0], far[1]), 1e-9);
    }

    @Test
    @DisplayName("a point ahead lands in the middle of the picture, one behind lands nowhere")
    void projects() {
        ViewPose view = ViewPose.looking(0, 0, 0, 0, 0, 1, 0, 1, 0, 60, 320, 180);
        double[] out = new double[2];
        assertTrue(ExteriorViewRules.project(view, 0, 0, 50, out));
        assertEquals(160, out[0], 1e-6);
        assertEquals(90, out[1], 1e-6);
        assertTrue(ExteriorViewRules.project(view, 0, 10, 50, out));
        assertTrue(out[1] < 90, "a point above is drawn higher up the picture");
        assertFalse(ExteriorViewRules.project(view, 0, 0, -50, out));
    }
}

package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.viewscreen.ViewerRequest;
import dev.voidcraft.model.viewscreen.ViewerSector;
import dev.voidcraft.model.viewscreen.ViewerSectorState;
import dev.voidcraft.model.viewscreen.ViewerStatus;
import dev.voidcraft.model.viewscreen.ViewerView;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0078 D8: which viewer keys are live, which is lit, and what each shortcut presses. */
class ViewerControlTest {

    @Test
    @DisplayName("with no viewer status yet every key is disabled and nothing is lit")
    void nothingBeforeTheStatusArrives() {
        for (ViewerControl control : ViewerControl.values()) {
            assertFalse(control.enabled(Optional.empty()), control.name());
            assertFalse(control.active(Optional.empty()), control.name());
        }
    }

    @Test
    @DisplayName("a view key is live only when its sector has a working camera; chase needs any working camera")
    void viewKeysFollowTheirSectors() {
        ViewerSectorState[] sectors = {
            ViewerSectorState.LIVE, ViewerSectorState.DEGRADED, ViewerSectorState.UNPOWERED,
            ViewerSectorState.NO_SIGNAL, ViewerSectorState.ABSENT, ViewerSectorState.ABSENT};
        Optional<ViewerStatus> status = Optional.of(new ViewerStatus(ViewerView.AFT, true, false, 1,
                ViewscreenSignalState.DEGRADED, sectors));
        assertTrue(ViewerControl.FWD.enabled(status));
        assertTrue(ViewerControl.AFT.enabled(status), "a damaged camera still shows a picture");
        assertFalse(ViewerControl.PORT.enabled(status), "no power");
        assertFalse(ViewerControl.STBD.enabled(status), "camera lost");
        assertFalse(ViewerControl.UP.enabled(status), "no camera");
        assertTrue(ViewerControl.CHASE.enabled(status));
        assertEquals(Optional.of(ViewerSectorState.UNPOWERED), ViewerControl.PORT.state(status.get()));
        assertEquals(Optional.empty(), ViewerControl.TRACK.state(status.get()));
        assertTrue(ViewerControl.AFT.active(status), "the view on screen is lit");
        assertFalse(ViewerControl.FWD.active(status));

        ViewerSectorState[] dark = new ViewerSectorState[ViewerSector.values().length];
        java.util.Arrays.fill(dark, ViewerSectorState.UNPOWERED);
        Optional<ViewerStatus> blackout = Optional.of(new ViewerStatus(ViewerView.CHASE, true, false, 1,
                ViewscreenSignalState.UNPOWERED, dark));
        assertFalse(ViewerControl.CHASE.enabled(blackout), "no working camera aboard, no chase view");
        assertTrue(ViewerControl.RESET.enabled(blackout), "reset is always allowed");
    }

    @Test
    @DisplayName("zoom keys stop at 1x and 8x, and TRACK is lit while tracking and then turns it off")
    void zoomAndTrack() {
        ViewerSectorState[] live = new ViewerSectorState[ViewerSector.values().length];
        java.util.Arrays.fill(live, ViewerSectorState.LIVE);
        Optional<ViewerStatus> wide = Optional.of(new ViewerStatus(ViewerView.FWD, false, false, 1,
                ViewscreenSignalState.LIVE, live));
        Optional<ViewerStatus> tight = Optional.of(new ViewerStatus(ViewerView.FWD, true, true, 8,
                ViewscreenSignalState.LIVE, live));
        assertFalse(ViewerControl.ZOOM_OUT.enabled(wide));
        assertTrue(ViewerControl.ZOOM_IN.enabled(wide));
        assertTrue(ViewerControl.ZOOM_OUT.enabled(tight));
        assertFalse(ViewerControl.ZOOM_IN.enabled(tight));
        assertFalse(ViewerControl.TRACK.active(wide));
        assertTrue(ViewerControl.TRACK.active(tight));
        assertEquals(ViewerRequest.TRACK_ON, ViewerControl.TRACK.request(wide));
        assertEquals(ViewerRequest.TRACK_OFF, ViewerControl.TRACK.request(tight));
    }

    @Test
    @DisplayName("every key has its own shortcut: 1 to 6, C, T, + and -, R; = and _ are + and - unshifted")
    void shortcuts() {
        Set<String> seen = new HashSet<>();
        for (ViewerControl control : ViewerControl.values()) {
            assertTrue(seen.add(control.shortcut()), control + " repeats " + control.shortcut());
            assertEquals(Optional.of(control), ViewerControl.ofShortcut(control.shortcut().charAt(0)));
        }
        assertEquals(Optional.of(ViewerControl.FWD), ViewerControl.ofShortcut('1'));
        assertEquals(Optional.of(ViewerControl.DOWN), ViewerControl.ofShortcut('6'));
        assertEquals(Optional.of(ViewerControl.CHASE), ViewerControl.ofShortcut('c'));
        assertEquals(Optional.of(ViewerControl.TRACK), ViewerControl.ofShortcut('t'));
        assertEquals(Optional.of(ViewerControl.ZOOM_IN), ViewerControl.ofShortcut('='));
        assertEquals(Optional.of(ViewerControl.ZOOM_OUT), ViewerControl.ofShortcut('_'));
        assertEquals(Optional.empty(), ViewerControl.ofShortcut('7'));
        assertEquals(Optional.empty(), ViewerControl.ofShortcut('x'));
    }
}

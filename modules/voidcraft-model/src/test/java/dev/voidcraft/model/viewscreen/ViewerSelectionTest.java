package dev.voidcraft.model.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0078 D3: what one press does to the ship's main viewer. */
class ViewerSelectionTest {

    @Test
    @DisplayName("the request order is pinned: the viewer's button ids are derived from it")
    void requestOrderIsPinned() {
        assertEquals(List.of("SHOW_FWD", "SHOW_AFT", "SHOW_PORT", "SHOW_STBD", "SHOW_UP", "SHOW_DOWN", "SHOW_CHASE",
                "TRACK_ON", "TRACK_OFF", "ZOOM_IN", "ZOOM_OUT", "RESET"),
                java.util.Arrays.stream(ViewerRequest.values()).map(Enum::name).toList());
        for (ViewerView view : ViewerView.values()) {
            assertEquals(Optional.of(view), ViewerRequest.show(view).view());
        }
        assertTrue(ViewerRequest.ZOOM_IN.view().isEmpty());
    }

    @Test
    @DisplayName("choosing a view keeps tracking and zoom; reset returns to the ship's default")
    void choosingAViewKeepsTheRest() {
        ViewerSelection tracked = ViewerSelection.DEFAULT.apply(ViewerRequest.TRACK_ON).apply(ViewerRequest.ZOOM_IN);
        ViewerSelection aft = tracked.apply(ViewerRequest.SHOW_AFT);
        assertEquals(new ViewerSelection(Optional.of(ViewerView.AFT), true, 2), aft);
        assertEquals(ViewerView.AFT, aft.effectiveView(ViewerView.FWD));
        assertEquals(ViewerView.PORT, ViewerSelection.DEFAULT.effectiveView(ViewerView.PORT));
        assertEquals(ViewerSelection.DEFAULT, aft.apply(ViewerRequest.RESET));
        assertFalse(aft.apply(ViewerRequest.TRACK_OFF).track());
    }

    @Test
    @DisplayName("zoom steps by powers of two and clamps at 1x and 8x")
    void zoomStepsAndClamps() {
        ViewerSelection selection = ViewerSelection.DEFAULT;
        assertEquals(1, selection.apply(ViewerRequest.ZOOM_OUT).zoom());
        int[] expected = {2, 4, 8, 8};
        for (int step : expected) {
            selection = selection.apply(ViewerRequest.ZOOM_IN);
            assertEquals(step, selection.zoom());
        }
        assertEquals(3, selection.zoomExponent());
        for (int exponent = -2; exponent <= 5; exponent++) {
            int zoom = ViewerSelection.zoomOfExponent(exponent);
            assertTrue(zoom >= 1 && zoom <= 8 && Integer.bitCount(zoom) == 1, String.valueOf(exponent));
        }
    }

    @Test
    @DisplayName("a zoom that is not 1, 2, 4 or 8 cannot be constructed")
    void badZoomIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ViewerSelection(Optional.empty(), false, 3));
        assertThrows(IllegalArgumentException.class, () -> new ViewerSelection(Optional.empty(), false, 16));
        assertThrows(IllegalArgumentException.class, () -> new ViewerSelection(Optional.empty(), false, 0));
    }
}

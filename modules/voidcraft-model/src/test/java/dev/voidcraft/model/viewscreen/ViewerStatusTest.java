package dev.voidcraft.model.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0078 D4: the viewer's status travels to a console as three menu data words. A menu's data slots
 * are sent as signed shorts, so every word must fit in fifteen bits and read back the same after sign
 * extension; and a console that has not been sent one must be able to tell.
 */
class ViewerStatusTest {

    @Test
    @DisplayName("every view, tracking, zoom, signal and sector state round-trips through the words")
    void roundTripsEverything() {
        ViewerSectorState[] states = ViewerSectorState.values();
        for (ViewerView view : ViewerView.values()) {
            for (ViewscreenSignalState signal : ViewscreenSignalState.values()) {
                for (int zoom = 1; zoom <= ViewerSelection.MAX_ZOOM; zoom *= 2) {
                    ViewerSectorState[] sectors = new ViewerSectorState[ViewerSector.values().length];
                    for (int index = 0; index < sectors.length; index++) {
                        sectors[index] = states[(index + view.ordinal() + zoom) % states.length];
                    }
                    boolean flag = (view.ordinal() + zoom) % 2 == 0;
                    ViewerStatus status = new ViewerStatus(view, flag, !flag, zoom, signal, sectors);
                    int[] words = status.words();
                    for (int word : words) {
                        assertTrue(word >= 0 && word < 0x8000, "a word fits a positive short: " + word);
                    }
                    assertEquals(Optional.of(status), ViewerStatus.read(words[0], words[1], words[2]));
                    // What a client's ContainerData actually holds after the short is sign-extended.
                    assertEquals(Optional.of(status), ViewerStatus.read(
                            (short) words[0], (short) words[1], (short) words[2]));
                }
            }
        }
    }

    @Test
    @DisplayName("an unsent status reads as absent, not as a forward view with every camera missing")
    void unsentReadsAbsent() {
        assertTrue(ViewerStatus.read(0, 0, 0).isEmpty());
    }

    @Test
    @DisplayName("the chase view's state is the best sector's: it needs one working camera aboard")
    void chaseIsTheBestSector() {
        ViewerSectorState[] sectors = {
            ViewerSectorState.ABSENT, ViewerSectorState.UNPOWERED, ViewerSectorState.NO_SIGNAL,
            ViewerSectorState.DEGRADED, ViewerSectorState.ABSENT, ViewerSectorState.ABSENT};
        ViewerStatus status = new ViewerStatus(ViewerView.CHASE, true, false, 1,
                ViewscreenSignalState.DEGRADED, sectors);
        assertEquals(ViewerSectorState.DEGRADED, status.chase());
        assertEquals(ViewerSectorState.DEGRADED, status.stateOf(ViewerView.CHASE));
        assertEquals(ViewerSectorState.UNPOWERED, status.stateOf(ViewerView.AFT));
        assertFalse(status.stateOf(ViewerView.AFT).selectable());
        assertTrue(status.stateOf(ViewerView.STBD).selectable());
        sectors[0] = ViewerSectorState.LIVE;
        assertEquals(ViewerSectorState.DEGRADED, status.state(ViewerSector.STBD), "the status copied its array");
        assertEquals(ViewerSectorState.ABSENT, status.state(ViewerSector.FWD));
    }

    @Test
    @DisplayName("a status needs one state per sector and a legal zoom")
    void invalidStatusesAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ViewerStatus(ViewerView.FWD, false, false, 1,
                ViewscreenSignalState.LIVE, new ViewerSectorState[5]));
        ViewerSectorState[] sectors = new ViewerSectorState[6];
        java.util.Arrays.fill(sectors, ViewerSectorState.LIVE);
        assertThrows(IllegalArgumentException.class, () -> new ViewerStatus(ViewerView.FWD, false, false, 6,
                ViewscreenSignalState.LIVE, sectors));
    }
}

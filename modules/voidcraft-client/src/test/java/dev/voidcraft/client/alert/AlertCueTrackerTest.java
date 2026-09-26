package dev.voidcraft.client.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.alert.ShipAlertEntry;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #161: an alert sounds its severity's cue on the edge, once, and never floods. */
class AlertCueTrackerTest {

    private final List<AlertCue> raised = new ArrayList<>();
    private final AlertCueSink sink = (cue, kind) -> raised.add(cue);
    private final AlertCueTracker tracker = new AlertCueTracker();

    @Test
    @DisplayName("a held alert sounds once when it appears, not every tick it stays")
    void edgeNotLevel() {
        ShipAlertBoard.Display reactor = display(row(ShipAlertKind.REACTOR_WARNING, AlertLevel.WARNING));
        for (long tick = 0; tick < 200; tick++) {
            tracker.update(reactor, tick, sink);
        }
        assertEquals(List.of(AlertCue.WARNING_TONE), raised);
    }

    @Test
    @DisplayName("a burst bringing many alerts up at once sounds only its worst severity")
    void worstEdgeWins() {
        tracker.update(display(
                row(ShipAlertKind.SHIELDS_HIT, AlertLevel.CAUTION),
                row(ShipAlertKind.TORPEDO_INCOMING, AlertLevel.CRITICAL),
                row(ShipAlertKind.TARGET_LOCK_LOST, AlertLevel.WARNING)), 0L, sink);
        assertEquals(List.of(AlertCue.CRITICAL_KLAXON), raised);
    }

    @Test
    @DisplayName("a severity repeats at most once per interval, and a rising level is a new edge")
    void rateLimitedAndEscalates() {
        ShipAlertBoard.Display none = display();
        for (long tick = 0; tick < AlertCueTracker.MIN_REPEAT_TICKS; tick += 2) {
            tracker.update(display(row(ShipAlertKind.SHIELDS_HIT, AlertLevel.CAUTION)), tick, sink);
            tracker.update(none, tick + 1, sink);
        }
        assertEquals(1, raised.size(), "flickering caution alerts chime once per interval");

        tracker.update(display(row(ShipAlertKind.DECOMPRESSION, AlertLevel.WARNING)), 100L, sink);
        tracker.update(display(row(ShipAlertKind.DECOMPRESSION, AlertLevel.CRITICAL)), 101L, sink);
        assertEquals(List.of(AlertCue.CAUTION_CHIME, AlertCue.WARNING_TONE, AlertCue.CRITICAL_KLAXON), raised);
        assertTrue(tracker.update(null, 102L, sink).isEmpty(), "leaving the ship sounds nothing");
    }

    private static ShipAlertEntry row(ShipAlertKind kind, AlertLevel level) {
        return new ShipAlertEntry(kind, level, Optional.empty(), 1, true, 0);
    }

    private static ShipAlertBoard.Display display(ShipAlertEntry... rows) {
        AlertLevel worst = AlertLevel.NOMINAL;
        for (ShipAlertEntry row : rows) {
            worst = row.level().compareTo(worst) > 0 ? row.level() : worst;
        }
        return new ShipAlertBoard.Display(ShipAlertProjection.Scope.HUD, worst, List.of(rows), 0);
    }
}

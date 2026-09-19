package dev.voidcraft.domain.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.pointdefense.InterceptOutcome;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PointDefenseVolleyEventTest {

    private static final ShipKey SHIP = new ShipKey(1L);
    private static final TickStamp TICK = new TickStamp(5L);

    private static PointDefenseVolleyEvent.Shot shot() {
        return new PointDefenseVolleyEvent.Shot(
                new ModelPoint(1.5, 0.5, 0.5), new ModelPoint(2.0, 0.0, 10.0), InterceptOutcome.HIT);
    }

    @Test
    @DisplayName("a volley holds the shots it was built with, and cannot be changed afterwards")
    void aVolleyIsImmutable() {
        List<PointDefenseVolleyEvent.Shot> shots = new ArrayList<>(List.of(shot()));
        PointDefenseVolleyEvent event = new PointDefenseVolleyEvent(SHIP, shots, TICK);
        shots.add(shot());

        assertEquals(1, event.shots().size(), "a later change to the caller's list must not reach the event");
        assertThrows(UnsupportedOperationException.class, () -> event.shots().add(shot()));
    }

    @Test
    @DisplayName("a volley with no shot is refused: nothing engaged means nothing to announce")
    void anEmptyVolleyIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new PointDefenseVolleyEvent(SHIP, List.of(), TICK));
    }

    @Test
    @DisplayName("a volley past the per-ship shot cap is refused")
    void aVolleyPastTheCapIsRefused() {
        List<PointDefenseVolleyEvent.Shot> shots = new ArrayList<>();
        for (int i = 0; i < PointDefenseVolleyEvent.MAX_SHOTS; i++) {
            shots.add(shot());
        }
        new PointDefenseVolleyEvent(SHIP, shots, TICK);
        shots.add(shot());

        assertThrows(IllegalArgumentException.class, () -> new PointDefenseVolleyEvent(SHIP, shots, TICK));
    }
}

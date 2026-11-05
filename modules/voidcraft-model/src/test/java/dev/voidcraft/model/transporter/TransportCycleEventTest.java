package dev.voidcraft.model.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.space.WorldPoint;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@code voidcraft:transporter_cycle}'s wire form. */
class TransportCycleEventTest {

    @Test
    @DisplayName("an event round-trips; a truncated or extended one is refused")
    void roundTrip() {
        TransportCycleEvent event = new TransportCycleEvent(TransportCycleEvent.Kind.UPDATE, UUID.randomUUID(), 21,
                List.of(new TransportCycleEvent.Leg(UUID.randomUUID(), new WorldPoint(1.5, 70, -3.5),
                        new WorldPoint(1040.5, 71, 2000.5))));
        assertEquals(event, TransportCycleEvent.decode(event.encode()));
        byte[] bytes = event.encode();
        assertThrows(IllegalArgumentException.class,
                () -> TransportCycleEvent.decode(Arrays.copyOf(bytes, bytes.length - 1)));
        assertThrows(IllegalArgumentException.class,
                () -> TransportCycleEvent.decode(Arrays.copyOf(bytes, bytes.length + 1)));
    }

    @org.junit.jupiter.api.Test
    void aViewerIsSentOnlyTheEndsNearThemAndSixteenLegsFitTheCap() {
        WorldPoint pad = new WorldPoint(0, 64, 0);
        WorldPoint far = new WorldPoint(500, 64, 0);
        TransportCycleEvent event = new TransportCycleEvent(TransportCycleEvent.Kind.START, new UUID(1, 2), 0,
                List.of(new TransportCycleEvent.Leg(new UUID(3, 4), pad, far)));
        TransportCycleEvent near = event.seenFrom(point -> point.x() < 100).orElseThrow();
        assertEquals(java.util.Optional.of(pad), near.legs().get(0).from());
        assertEquals(java.util.Optional.empty(), near.legs().get(0).to(), "the far end is not told");
        assertEquals(near, TransportCycleEvent.decode(near.encode()));
        assertEquals(java.util.Optional.empty(), event.seenFrom(point -> false));
        TransportCycleEvent full = new TransportCycleEvent(TransportCycleEvent.Kind.UPDATE, new UUID(1, 2), 9,
                java.util.Collections.nCopies(TransportCycleEvent.MAX_LEGS,
                        new TransportCycleEvent.Leg(new UUID(3, 4), pad, far)));
        org.junit.jupiter.api.Assertions.assertTrue(full.encode().length <= TransportCycleEvent.MAX_BYTES);
        assertEquals(full, TransportCycleEvent.decode(full.encode()));
    }
}

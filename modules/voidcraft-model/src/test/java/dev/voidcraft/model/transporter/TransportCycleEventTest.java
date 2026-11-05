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
}

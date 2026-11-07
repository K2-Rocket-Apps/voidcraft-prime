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

    @Test
    @DisplayName("the look and the commit tick cross the wire; involuntary and emergency are never drawn standard")
    void lookAndCommit() {
        WorldPoint pad = new WorldPoint(0, 64, 0);
        TransportCycleEvent involuntary = new TransportCycleEvent(TransportCycleEvent.Kind.START, new UUID(1, 2), 0,
                List.of(new TransportCycleEvent.Leg(new UUID(3, 4), pad, pad)),
                TransportCycleEvent.Look.INVOLUNTARY, 64);
        TransportCycleEvent decoded = TransportCycleEvent.decode(involuntary.encode());
        assertEquals(TransportCycleEvent.Look.INVOLUNTARY, decoded.look());
        assertEquals(64, decoded.commitTick());
        assertEquals(involuntary.look(), involuntary.seenFrom(point -> true).orElseThrow().look());
        assertEquals(64, involuntary.seenFrom(point -> true).orElseThrow().commitTick());
        assertEquals(TransportCycleEvent.Look.INVOLUNTARY,
                TransportCycleEvent.Look.of(TransportOperationKind.INVOLUNTARY));
        assertEquals(TransportCycleEvent.Look.EMERGENCY,
                TransportCycleEvent.Look.of(TransportOperationKind.EMERGENCY_RECALL));
        for (TransportOperationKind kind : List.of(TransportOperationKind.VOLUNTARY, TransportOperationKind.RECALL,
                TransportOperationKind.REMOTE_BEAM_UP)) {
            assertEquals(TransportCycleEvent.Look.STANDARD, TransportCycleEvent.Look.of(kind));
        }
        assertThrows(IllegalArgumentException.class, () -> new TransportCycleEvent(TransportCycleEvent.Kind.START,
                new UUID(1, 2), 0, List.of(), TransportCycleEvent.Look.STANDARD, 0));
        byte[] bytes = involuntary.encode();
        bytes[1 + 1 + 16 + 4] = 9;
        assertThrows(IllegalArgumentException.class, () -> TransportCycleEvent.decode(bytes), "an unknown look");
    }
}

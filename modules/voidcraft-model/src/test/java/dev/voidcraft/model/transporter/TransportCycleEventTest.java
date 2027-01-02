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
        assertEquals(java.util.Optional.of(new TransportCycleEvent.End(pad)), near.legs().get(0).from());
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

    private static TransportCycleEvent.End onDeck(WorldPoint at, long ship, double x, double y, double z) {
        return new TransportCycleEvent.End(at, java.util.Optional.of(new TransportCycleEvent.Deck(ship, x, y, z)));
    }

    @Test
    @DisplayName("version 4 names each end's deck, or none for the open world, and whether the move was made")
    void decksCrossTheWire() {
        TransportCycleEvent.End deck = onDeck(new WorldPoint(1.5, 70, -3.5), 42L, 2_048_000.5, 129, 2_048_010.5);
        TransportCycleEvent.End open = new TransportCycleEvent.End(new WorldPoint(1040.5, 71, 2000.5),
                java.util.Optional.empty());
        TransportCycleEvent event = new TransportCycleEvent(TransportCycleEvent.Kind.UPDATE, new UUID(5, 6), 40,
                List.of(new TransportCycleEvent.Leg(new UUID(3, 4), java.util.Optional.of(deck),
                        java.util.Optional.of(open))), TransportCycleEvent.Look.STANDARD, 32, true);
        TransportCycleEvent decoded = TransportCycleEvent.decode(event.encode());
        assertEquals(event, decoded);
        assertEquals(4, TransportCycleEvent.VERSION);
        assertEquals(42L, decoded.legs().get(0).from().orElseThrow().deck().orElseThrow().ship());
        assertEquals(java.util.Optional.empty(), decoded.legs().get(0).to().orElseThrow().deck());
        org.junit.jupiter.api.Assertions.assertTrue(decoded.committed(), "a late joiner is told the move was made");
        TransportCycleEvent plain = new TransportCycleEvent(TransportCycleEvent.Kind.UPDATE, new UUID(5, 6), 20,
                List.of(new TransportCycleEvent.Leg(new UUID(3, 4), new WorldPoint(0, 64, 0),
                        new WorldPoint(9, 64, 0))));
        assertEquals(plain, TransportCycleEvent.decode(plain.encode()));
        org.junit.jupiter.api.Assertions.assertFalse(plain.committed());
        org.junit.jupiter.api.Assertions.assertTrue(new TransportCycleEvent(TransportCycleEvent.Kind.COMMIT,
                new UUID(5, 6), 32, plain.legs()).committed(), "a commit is its own news");
    }

    @Test
    @DisplayName("sixteen legs with both decks fit the cap, and one byte over it is refused")
    void sixteenFullLegsFit() {
        TransportCycleEvent.End from = onDeck(new WorldPoint(1.5, 70, -3.5), Long.MAX_VALUE, 1e7, 300, -1e7);
        TransportCycleEvent.End to = onDeck(new WorldPoint(-9.5, 64, 3.5), Long.MIN_VALUE, -1e7, -60, 1e7);
        TransportCycleEvent full = new TransportCycleEvent(TransportCycleEvent.Kind.UPDATE, new UUID(1, 2), 9,
                java.util.Collections.nCopies(TransportCycleEvent.MAX_LEGS, new TransportCycleEvent.Leg(
                        new UUID(3, 4), java.util.Optional.of(from), java.util.Optional.of(to))),
                TransportCycleEvent.Look.EMERGENCY, 32, true);
        byte[] bytes = full.encode();
        assertEquals(TransportCycleEvent.MAX_BYTES, bytes.length, "the cap is what sixteen full legs need");
        assertEquals(full, TransportCycleEvent.decode(bytes));
        assertThrows(IllegalArgumentException.class,
                () -> TransportCycleEvent.decode(Arrays.copyOf(bytes, bytes.length + 1)), "too many bytes");
    }

    @Test
    @DisplayName("a wrong version, a number that is not finite and a bad end flag are refused")
    void refusals() {
        TransportCycleEvent event = new TransportCycleEvent(TransportCycleEvent.Kind.START, new UUID(1, 2), 0,
                List.of(new TransportCycleEvent.Leg(new UUID(3, 4), java.util.Optional.of(onDeck(
                        new WorldPoint(0, 64, 0), 7L, 10, 20, 30)), java.util.Optional.empty())));
        byte[] old = event.encode();
        old[0] = 3;
        assertThrows(IllegalArgumentException.class, () -> TransportCycleEvent.decode(old), "version 3");
        byte[] bytes = event.encode();
        int deckX = bytes.length - 24;
        java.nio.ByteBuffer.wrap(bytes).putDouble(deckX, Double.NaN);
        assertThrows(IllegalArgumentException.class, () -> TransportCycleEvent.decode(bytes), "a deck at NaN");
        byte[] infinite = event.encode();
        java.nio.ByteBuffer.wrap(infinite).putDouble(deckX, Double.POSITIVE_INFINITY);
        assertThrows(IllegalArgumentException.class, () -> TransportCycleEvent.decode(infinite), "at infinity");
        byte[] worldNaN = event.encode();
        java.nio.ByteBuffer.wrap(worldNaN).putDouble(deckX - 8 - 24, Double.NaN);
        assertThrows(IllegalArgumentException.class, () -> TransportCycleEvent.decode(worldNaN), "a world NaN");
        assertThrows(IllegalArgumentException.class, () -> new TransportCycleEvent.Deck(1L, 0, Double.NaN, 0));
        byte[] flags = event.encode();
        flags[27 + 16] = 8;
        assertThrows(IllegalArgumentException.class, () -> TransportCycleEvent.decode(flags),
                "a deck for an end not named");
        assertThrows(IllegalArgumentException.class, () -> TransportCycleEvent.decode(new byte[0]));
    }

    @Test
    @DisplayName("a viewer near one end is told neither the other end's place nor its ship")
    void theFarEndsShipIsNotTold() {
        TransportCycleEvent.End here = onDeck(new WorldPoint(0, 64, 0), 11L, 100, 64, 100);
        TransportCycleEvent.End there = onDeck(new WorldPoint(500, 64, 0), 99L, 900, 64, 900);
        TransportCycleEvent event = new TransportCycleEvent(TransportCycleEvent.Kind.START, new UUID(1, 2), 0,
                List.of(new TransportCycleEvent.Leg(new UUID(3, 4), java.util.Optional.of(here),
                        java.util.Optional.of(there))));
        TransportCycleEvent near = TransportCycleEvent.decode(event.seenFrom(point -> point.x() < 100).orElseThrow()
                .encode());
        assertEquals(java.util.Optional.of(here), near.legs().get(0).from());
        assertEquals(java.util.Optional.empty(), near.legs().get(0).to());
        byte[] told = event.seenFrom(point -> point.x() < 100).orElseThrow().encode();
        byte[] farShip = java.nio.ByteBuffer.allocate(8).putLong(99L).array();
        byte[] farX = java.nio.ByteBuffer.allocate(8).putDouble(500).array();
        for (byte[] secret : List.of(farShip, farX)) {
            for (int i = 0; i + secret.length <= told.length; i++) {
                org.junit.jupiter.api.Assertions.assertFalse(Arrays.equals(Arrays.copyOfRange(told, i,
                        i + secret.length), secret), "the far end's ship or place is in the bytes at " + i);
            }
        }
        TransportCycleEvent farSide = event.seenFrom(point -> point.x() > 100).orElseThrow();
        assertEquals(java.util.Optional.empty(), farSide.legs().get(0).from(), "and the other way round");
    }
}

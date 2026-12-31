package dev.voidcraft.contract.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/**
 * A client's hello restarts its stream, and a restarted stream sends everything in range again: without a gate one
 * client sending hellos as fast as it can makes the server resend everything every tick.
 */
class HelloGateTest {

    @Test
    void theFirstHelloAppliesAtOnce() {
        HelloGate gate = new HelloGate();
        assertTrue(gate.offer(5, 100), "nothing to wait for");
        assertEquals(OptionalInt.empty(), gate.due(100));
    }

    @Test
    void hellosInsideTheGapAreHeldAndOnlyTheLastIsApplied() {
        HelloGate gate = new HelloGate();
        assertTrue(gate.offer(5, 100));
        // Red without the gate: each of these would restart the stream.
        for (int i = 1; i < HelloGate.GAP_TICKS; i++) {
            assertFalse(gate.offer(5 + i, 100 + i), "a hello " + i + " ticks after the last is held");
        }
        assertEquals(OptionalInt.empty(), gate.due(100 + HelloGate.GAP_TICKS - 1), "not yet");
        // A held hello is never lost: the client emptied its store when it sent it, so it must be answered.
        assertEquals(OptionalInt.of(5 + HelloGate.GAP_TICKS - 1), gate.due(100 + HelloGate.GAP_TICKS));
        assertEquals(OptionalInt.empty(), gate.due(100 + HelloGate.GAP_TICKS + 1), "answered once");
    }

    @Test
    void aHeldHelloStartsTheNextGap() {
        HelloGate gate = new HelloGate();
        gate.offer(1, 0);
        gate.offer(2, 1);
        assertEquals(OptionalInt.of(2), gate.due(HelloGate.GAP_TICKS));
        assertFalse(gate.offer(3, HelloGate.GAP_TICKS + 1), "the held one counted as applied");
        assertTrue(gate.offer(4, 2 * HelloGate.GAP_TICKS + 1));
        assertEquals(OptionalInt.empty(), gate.due(3 * HelloGate.GAP_TICKS), "the held 3 gave way to 4");
    }

    @Test
    void sendingNothingAtAllWaitsForNothing() {
        HelloGate gate = new HelloGate();
        assertEquals(OptionalInt.empty(), gate.due(1_000));
        assertTrue(gate.offer(9, 1_000));
    }
}

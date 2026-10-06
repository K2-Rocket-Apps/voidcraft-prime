package dev.voidcraft.domain.lifesupport;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.space.WorldVector;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0107's zero-g: pure drift, and the only control is pushing off something you are touching. */
class WeightlessMotionTest {

    private static final WorldVector DRIFT = new WorldVector(0.4, -0.1, 2.5);

    @Test
    @DisplayName("drifting with nothing to touch keeps its velocity exactly: no gravity, no drag, no input")
    void driftIsConserved() {
        assertEquals(DRIFT, WeightlessMotion.next(DRIFT, false, Optional.empty()));
        assertEquals(DRIFT, WeightlessMotion.next(DRIFT, false, Optional.of(new WorldVector(0, 1, 0))),
                "keys do nothing in open space");
    }

    @Test
    @DisplayName("touching something with no push held grabs it: the drift stops")
    void contactGrabs() {
        assertEquals(WorldVector.ZERO, WeightlessMotion.next(DRIFT, true, Optional.empty()));
    }

    @Test
    @DisplayName("pushing off goes the way the push points, at one fixed speed")
    void pushOff() {
        WorldVector out = WeightlessMotion.next(WorldVector.ZERO, true, Optional.of(new WorldVector(0, 0, 7)));
        assertEquals(new WorldVector(0, 0, WeightlessMotion.PUSH_SPEED_PER_TICK), out);
        WorldVector diagonal = WeightlessMotion.next(DRIFT, true, Optional.of(new WorldVector(1, 1, 0)));
        assertEquals(WeightlessMotion.PUSH_SPEED_PER_TICK, diagonal.length(), 1e-12);
        assertEquals(diagonal.x(), diagonal.y(), 1e-12);
    }

    @Test
    @DisplayName("a zero push is a grab, not a division by zero")
    void zeroPushGrabs() {
        assertEquals(WorldVector.ZERO, WeightlessMotion.next(DRIFT, true, Optional.of(WorldVector.ZERO)));
    }
}

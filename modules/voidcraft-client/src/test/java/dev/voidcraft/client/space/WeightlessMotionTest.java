package dev.voidcraft.client.space;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.space.WorldVector;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0107's zero-g: pure drift. Touching something lets you hold on (sneak) or push off (move
 * keys, jump); otherwise collision does what collision does and the drift carries on.
 */
class WeightlessMotionTest {

    private static final WorldVector DRIFT = new WorldVector(0.4, -0.1, 2.5);
    private static final WorldVector HULL = new WorldVector(1.0, 0.0, 0.0);
    private static final Optional<WorldVector> NONE = Optional.empty();

    @Test
    @DisplayName("touching nothing, velocity is kept exactly: no gravity, no drag, and keys do nothing")
    void driftIsConserved() {
        assertEquals(DRIFT, WeightlessMotion.next(DRIFT, NONE, false, NONE));
        assertEquals(DRIFT, WeightlessMotion.next(DRIFT, NONE, true, Optional.of(new WorldVector(0, 1, 0))),
                "sneak and keys do nothing in open space");
    }

    @Test
    @DisplayName("touching something with no key held changes nothing: the engine's collision slides you along it")
    void touchingAloneDoesNotStop() {
        // A review found the first revision stopped dead on contact, and since a stopped player's
        // move sets no collision flag, they could never push off again. Touching is not holding.
        assertEquals(DRIFT, WeightlessMotion.next(DRIFT, Optional.of(WorldVector.ZERO), false, NONE));
    }

    @Test
    @DisplayName("holding on matches the surface: at rest beside a hull at rest, carried by a hull that moves")
    void holdingMatchesTheSurface() {
        assertEquals(WorldVector.ZERO, WeightlessMotion.next(DRIFT, Optional.of(WorldVector.ZERO), true, NONE));
        assertEquals(HULL, WeightlessMotion.next(DRIFT, Optional.of(HULL), true, NONE));
    }

    @Test
    @DisplayName("pushing off leaves at one fixed speed relative to the surface, the way the push points")
    void pushOffIsRelativeToTheSurface() {
        WorldVector out = WeightlessMotion.next(WorldVector.ZERO, Optional.of(WorldVector.ZERO), false,
                Optional.of(new WorldVector(0, 0, 7)));
        assertEquals(new WorldVector(0, 0, WeightlessMotion.PUSH_SPEED_PER_TICK), out);
        WorldVector offHull = WeightlessMotion.next(DRIFT, Optional.of(HULL), false,
                Optional.of(new WorldVector(0, 1, 0)));
        assertEquals(1.0, offHull.x(), 1e-12);
        assertEquals(WeightlessMotion.PUSH_SPEED_PER_TICK, offHull.y(), 1e-12);
    }

    @Test
    @DisplayName("a push wins over sneak, so holding on and pushing off is a push")
    void pushWinsOverHold() {
        WorldVector out = WeightlessMotion.next(DRIFT, Optional.of(WorldVector.ZERO), true,
                Optional.of(new WorldVector(1, 0, 0)));
        assertEquals(new WorldVector(WeightlessMotion.PUSH_SPEED_PER_TICK, 0, 0), out);
    }

    @Test
    @DisplayName("a zero push is no push")
    void zeroPushIsNoPush() {
        assertEquals(DRIFT, WeightlessMotion.next(DRIFT, Optional.of(WorldVector.ZERO), false,
                Optional.of(WorldVector.ZERO)));
    }
}

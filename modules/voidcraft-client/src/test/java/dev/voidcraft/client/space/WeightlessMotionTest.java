package dev.voidcraft.client.space;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0107's zero-g: pure drift. Touching something lets you hold on (sneak) or push off it (move
 * keys, jump) — away from it, never along it; otherwise collision does what collision does.
 */
class WeightlessMotionTest {

    private static final WorldVector DRIFT = new WorldVector(0.4, -0.1, 2.5);
    private static final WorldVector HULL = new WorldVector(1.0, 0.0, 0.0);
    private static final Optional<WorldVector> NONE = Optional.empty();
    /** Standing against a floor: the touched face is below. */
    private static final List<WorldVector> FLOOR = List.of(new WorldVector(0, -1, 0));

    private static Optional<WeightlessMotion.Surface> on(WorldVector velocity, List<WorldVector> faces) {
        return Optional.of(new WeightlessMotion.Surface(velocity, faces));
    }

    @Test
    @DisplayName("touching nothing, velocity is kept exactly: no gravity, no drag, and keys do nothing")
    void driftIsConserved() {
        assertEquals(DRIFT, WeightlessMotion.next(DRIFT, Optional.empty(), false, NONE));
        assertEquals(DRIFT, WeightlessMotion.next(DRIFT, Optional.empty(), true, Optional.of(new WorldVector(0, 1, 0))),
                "sneak and keys do nothing in open space");
    }

    @Test
    @DisplayName("touching something with no key held changes nothing: the engine's collision slides you along it")
    void touchingAloneDoesNotStop() {
        // A review found the first revision stopped dead on contact, and since a stopped player's
        // move sets no collision flag, they could never push off again. Touching is not holding.
        assertEquals(DRIFT, WeightlessMotion.next(DRIFT, on(WorldVector.ZERO, FLOOR), false, NONE));
    }

    @Test
    @DisplayName("holding on matches the surface: at rest beside a hull at rest, carried by a hull that moves")
    void holdingMatchesTheSurface() {
        assertEquals(WorldVector.ZERO, WeightlessMotion.next(DRIFT, on(WorldVector.ZERO, FLOOR), true, NONE));
        assertEquals(HULL, WeightlessMotion.next(DRIFT, on(HULL, FLOOR), true, NONE));
    }

    @Test
    @DisplayName("pushing off leaves at one fixed speed relative to the surface, the way the push points")
    void pushOffIsRelativeToTheSurface() {
        WorldVector out = WeightlessMotion.next(WorldVector.ZERO, on(WorldVector.ZERO, FLOOR), false,
                Optional.of(new WorldVector(0, 7, 0)));
        assertEquals(new WorldVector(0, WeightlessMotion.PUSH_SPEED_PER_TICK, 0), out);
        WorldVector offHull = WeightlessMotion.next(DRIFT, on(HULL, FLOOR), false,
                Optional.of(new WorldVector(0, 1, 0)));
        assertEquals(1.0, offHull.x(), 1e-12);
        assertEquals(WeightlessMotion.PUSH_SPEED_PER_TICK, offHull.y(), 1e-12);
    }

    @Test
    @DisplayName("a push along the surface is no push: there is no crawling along a hull (owner's ruling)")
    void noCrawling() {
        assertEquals(DRIFT, WeightlessMotion.next(DRIFT, on(WorldVector.ZERO, FLOOR), false,
                Optional.of(new WorldVector(1, 0, 0))), "flat along the floor");
        assertEquals(DRIFT, WeightlessMotion.next(DRIFT, on(WorldVector.ZERO, FLOOR), false,
                Optional.of(new WorldVector(1, -0.5, 0))), "into the floor");
        assertEquals(WorldVector.ZERO, WeightlessMotion.next(DRIFT, on(WorldVector.ZERO, FLOOR), true,
                Optional.of(new WorldVector(1, 0, 0))), "a refused push while sneaking is still a hold");
    }

    @Test
    @DisplayName("a push that leaves the surface at an angle is a push, along its own direction")
    void angledPushOff() {
        WorldVector out = WeightlessMotion.next(WorldVector.ZERO, on(WorldVector.ZERO, FLOOR), false,
                Optional.of(new WorldVector(1, 1, 0)));
        assertEquals(WeightlessMotion.PUSH_SPEED_PER_TICK, out.length(), 1e-12);
        assertEquals(out.x(), out.y(), 1e-12);
    }

    @Test
    @DisplayName("between two walls you can still leave one of them at an angle")
    void corridor() {
        List<WorldVector> walls = List.of(new WorldVector(1, 0, 0), new WorldVector(-1, 0, 0));
        WorldVector out = WeightlessMotion.next(WorldVector.ZERO, on(WorldVector.ZERO, walls), false,
                Optional.of(new WorldVector(0.5, 0, 1)));
        assertEquals(WeightlessMotion.PUSH_SPEED_PER_TICK, out.length(), 1e-12);
        assertEquals(WorldVector.ZERO, WeightlessMotion.next(WorldVector.ZERO, on(WorldVector.ZERO, walls), false,
                Optional.of(new WorldVector(0, 0, 1))), "straight down the corridor is along both walls");
    }

    @Test
    @DisplayName("a push wins over sneak, so holding on and pushing off is a push")
    void pushWinsOverHold() {
        WorldVector out = WeightlessMotion.next(DRIFT, on(WorldVector.ZERO, FLOOR), true,
                Optional.of(new WorldVector(0, 1, 0)));
        assertEquals(new WorldVector(0, WeightlessMotion.PUSH_SPEED_PER_TICK, 0), out);
    }

    @Test
    @DisplayName("a zero push is no push")
    void zeroPushIsNoPush() {
        assertEquals(DRIFT, WeightlessMotion.next(DRIFT, on(WorldVector.ZERO, FLOOR), false,
                Optional.of(WorldVector.ZERO)));
    }
}

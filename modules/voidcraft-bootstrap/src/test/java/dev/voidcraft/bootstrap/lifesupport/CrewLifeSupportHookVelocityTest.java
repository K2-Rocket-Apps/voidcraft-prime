package dev.voidcraft.bootstrap.lifesupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What the server takes for a weightless player's velocity: a step they walked, never a jump they were sent. */
class CrewLifeSupportHookVelocityTest {

    private static final WorldPoint ORIGIN = new WorldPoint(0.5, 128.5, 0.5);

    @Test
    @DisplayName("a step between two weightless ticks is the velocity")
    void aStep() {
        Optional<WorldVector> step = CrewLifeSupportHook.observedVelocity(true, ORIGIN,
                new WorldPoint(0.5 + 0.3, 128.5, 0.5 - 0.1));
        assertTrue(step.isPresent());
        assertEquals(0.3, step.get().x(), 1e-9);
        assertEquals(-0.1, step.get().z(), 1e-9);
    }

    @Test
    @DisplayName("arriving from somewhere else is no step: a player who was not weightless last tick, or was not "
            + "tracked, has no velocity to read")
    void arrivingIsNotAStep() {
        WorldPoint overworldSpawn = new WorldPoint(0.5, 64.0, 0.5);
        WorldPoint inSpace = new WorldPoint(150_000.5, 128.5, 3_000.5);
        assertEquals(Optional.empty(), CrewLifeSupportHook.observedVelocity(false, overworldSpawn, inSpace));
        assertEquals(Optional.empty(), CrewLifeSupportHook.observedVelocity(true, null, inSpace));
    }

    @Test
    @DisplayName("a teleport inside space is no step either: past 32 m in a tick is a jump, so a velocity of 150 km a "
            + "tick is never handed to the server (and sent to the client with the next knockback)")
    void aTeleportIsNotAStep() {
        assertEquals(Optional.empty(), CrewLifeSupportHook.observedVelocity(true, ORIGIN,
                new WorldPoint(150_000.5, 128.5, 3_000.5)));
        assertEquals(Optional.empty(), CrewLifeSupportHook.observedVelocity(true, ORIGIN,
                new WorldPoint(0.5 + 32.1, 128.5, 0.5)));
        assertTrue(CrewLifeSupportHook.observedVelocity(true, ORIGIN, new WorldPoint(0.5 + 31.9, 128.5, 0.5))
                .isPresent(), "a ship under thrust is still a step");
    }
}

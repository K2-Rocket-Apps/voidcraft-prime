package dev.voidcraft.model.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ProjectileStateTest {

    private static ProjectileTuning torpedoTuning() {
        return new ProjectileTuning(
                PropulsionSpec.torpedoDefaults(),
                WarheadSpec.torpedoDefaults(),
                GuidanceMode.LOCK_FOLLOWING);
    }

    @Test
    void withMotionReplacesOnlyPositionVelocityAndTravelled() {
        ProjectileState initial = new ProjectileState(
                new ProjectileKey(1L), new ShipKey(1L), new ComponentKey(1L), torpedoTuning(),
                Optional.empty(), WorldPoint.ORIGIN, WorldVector.ZERO, 0, LockQuality.NONE,
                ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L);

        ProjectileState moved = initial.withMotion(
                new WorldPoint(10, 0, 0), new WorldVector(1, 0, 0), 10);

        assertEquals(new WorldPoint(10, 0, 0), moved.position());
        assertEquals(new WorldVector(1, 0, 0), moved.velocity());
        assertEquals(10, moved.travelledMetres());
        assertEquals(initial.key(), moved.key());
        assertEquals(initial.phase(), moved.phase());
    }
}

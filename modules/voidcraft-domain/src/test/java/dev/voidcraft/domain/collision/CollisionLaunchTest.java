package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.Test;

class CollisionLaunchTest {
    @Test
    void angledApproachStillIntersectsTargetAndPreservesRunupAndSpeed() {
        WorldPoint aim = new WorldPoint(0, 80, 40);
        var launch = CollisionLaunch.graze(new WorldPoint(0, 80, 0), aim, 10, 45);
        assertEquals(-28.284271247, launch.origin().x(), 1e-8);
        assertEquals(11.715728753, launch.origin().z(), 1e-8);
        assertEquals(10, launch.velocity().length(), 1e-10);
        WorldPoint atTarget = launch.origin().plus(launch.velocity().scaled(4));
        assertEquals(0, atTarget.x(), 1e-10);
        assertEquals(40, atTarget.z(), 1e-10);
    }
}

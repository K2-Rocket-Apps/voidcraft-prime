package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.vessel.ShipPlatePlan;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The yaw-to-cardinal snap, checked against Minecraft's own {@code Direction.fromYRot}.
 *
 * <p>This test exists because the obvious one is worthless. {@link ShipPlatePlan} reimplements
 * Minecraft's rounding rather than calling it, so that the placement arithmetic stays free of
 * Minecraft types and can be unit tested in a plain JVM — and a test that asserts the
 * reimplementation against a hand-written table of "0 is south, 90 is west" is asserting the author's
 * belief against a second copy of the same belief. If the belief were wrong, that test would pass and
 * every test plate would be built behind the player.
 *
 * <p>So this one uses the real thing as the oracle. It is a separate class from
 * {@code ShipPlatePlanTest} on purpose: that class must stay runnable without Minecraft, and this
 * one deliberately is not. {@code Direction} is a plain enum with no registry or bootstrap
 * dependency, which is what makes naming it here cheap.
 */
class ShipPlatePlanDirectionParityTest {

    @Test
    @DisplayName("every yaw snaps to the same cardinal Minecraft's own Direction.fromYRot picks")
    void snapMatchesMinecraftAcrossTheWholeRange() {
        // Well past a full turn in both directions: Minecraft reports yaw unbounded, and the two
        // implementations have to agree about negatives and about multi-turn values, not just about
        // the four textbook angles.
        for (float yaw = -725.0f; yaw <= 725.0f; yaw += 0.5f) {
            Direction expected = Direction.fromYRot(yaw);
            assertEquals(
                    expected.getStepX(),
                    ShipPlatePlan.facingStepX(yaw),
                    "x step disagreed at yaw " + yaw + " (Minecraft says " + expected + ")");
            assertEquals(
                    expected.getStepZ(),
                    ShipPlatePlan.facingStepZ(yaw),
                    "z step disagreed at yaw " + yaw + " (Minecraft says " + expected + ")");
        }
    }

    @Test
    @DisplayName("the plate is placed along that cardinal, at exactly the standoff distance")
    void plateSitsAlongTheCardinalMinecraftPicks() {
        for (float yaw = -180.0f; yaw <= 180.0f; yaw += 7.5f) {
            Direction expected = Direction.fromYRot(yaw);
            ShipPlatePlan plan =
                    ShipPlatePlan.inFrontOf(new dev.voidcraft.model.space.WorldPoint(0.5, 64.0, 0.5), yaw);
            assertEquals(
                    expected.getStepX() * ShipPlatePlan.STANDOFF_BLOCKS, plan.centreX(),
                    "plate x at yaw " + yaw);
            assertEquals(
                    expected.getStepZ() * ShipPlatePlan.STANDOFF_BLOCKS, plan.centreZ(),
                    "plate z at yaw " + yaw);
            assertEquals(64, plan.centreY());
        }
    }
}

package dev.voidcraft.adapter.fabric.drone;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.space.ModelPoint;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class DroneRenderSamplesTest {

    @Test
    void lateObserverKeepsSubpixelPositionsAtTheShipyardLimitAndStopsAtTheLastSample() {
        BlockPos dock = new BlockPos(29_999_000, 119, -29_999_000);
        ModelPoint first = new ModelPoint(dock.getX() + .50125, 120.75, dock.getZ() - 17.125);
        ModelPoint next = new ModelPoint(dock.getX() + .52625, 120.50, dock.getZ() - 17.15);
        DroneRenderSamples samples = new DroneRenderSamples();
        samples.receive(DroneRenderSamples.offset(dock, first), 800);
        assertPose(first, samples.position(dock, 800, 0));
        samples.receive(DroneRenderSamples.offset(dock, next), 802);
        assertPose(new ModelPoint(dock.getX() + .51375, 120.625, dock.getZ() - 17.1375),
                samples.position(dock, 803, 0));
        assertPose(next, samples.position(dock, 807, .5f));
    }

    @Test
    void anEarlyPacketStartsFromTheDisplayedPositionWithoutJumpingAhead() {
        DroneRenderSamples samples = new DroneRenderSamples();
        BlockPos dock = BlockPos.ZERO;
        samples.receive(DroneRenderSamples.offset(dock, new ModelPoint(0, 0, 0)), 10);
        samples.receive(DroneRenderSamples.offset(dock, new ModelPoint(2, 0, 0)), 12);
        samples.receive(DroneRenderSamples.offset(dock, new ModelPoint(3, 0, 0)), 13);
        assertEquals(1, samples.position(dock, 13, 0).x, 1e-6);
        assertEquals(2, samples.position(dock, 13, .5f).x, 1e-6);
        assertEquals(3, samples.position(dock, 14, 0).x, 1e-6);
    }

    private static void assertPose(ModelPoint expected, Vec3 actual) {
        assertEquals(expected.x(), actual.x, 1e-6);
        assertEquals(expected.y(), actual.y, 1e-6);
        assertEquals(expected.z(), actual.z, 1e-6);
    }
}

package dev.voidcraft.bootstrap.drone;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;

class BayClearanceVolumeTest {

    @Test
    void bankingTheCarrierDoesNotObstructTheShaftWithAPlayerOutsideItsActualSweep() {
        var region = BlockRegion.between(new BlockCell(1000000, 0, -40), new BlockCell(1000000, 5, -40));
        var frame = new ShipFrame(new DimensionKey("voidcraft", "space"), new ModelPoint(1000000.5, 3, -39.5),
                new WorldPoint(500, 100, -70), Rotation.ofAxisAngle(0, 0, 1, Math.PI / 4), 1);
        var swept = new BayClearanceVolume(frame, region, null);
        var beside = new AABB(501.7, 101.7, -70.2, 502, 102, -69.8);
        assertTrue(swept.bounds().intersects(beside), "the broad axis-aligned box contains this candidate");
        assertFalse(swept.intersects(beside));
        assertTrue(swept.intersects(new AABB(498.2, 101.5, -70.2, 498.5, 101.8, -69.8)));
        var relative = new BayClearanceVolume(frame, region, frame);
        assertTrue(relative.intersects(new AABB(1000000.2, 1, -39.8, 1000000.8, 2, -39.2)));
        assertFalse(relative.intersects(new AABB(1000001, 0, -40, 1000002, 6, -39)));
    }
}

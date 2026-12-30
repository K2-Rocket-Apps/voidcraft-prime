package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** From the camera's place to the held ship's own blocks, whose seams the grip lights. */
class HeldHullTest {

    @Test
    void herSeamsAreFoundToAHundredthOfABlockFarFromTheWorldsMiddle() {
        // A ship's yard lies some 28 million blocks out, where a float counts in twos.
        Matrix4d ship = new Matrix4d().translation(812.4, 91.2, -4022.9).rotateY(0.7).rotateX(-0.3)
                .translate(-28672000.0, -128.0, -12288000.0);
        Vector3d camera = new Vector3d(790.0, 100.0, -4000.0);
        ModelPoint grip = new ModelPoint(28672003.5, 131.5, 12287990.5);
        BeamPainter.Hull hull = TractorLook.hull(ship, camera, grip, BlockRegion.between(
                new BlockCell(28671990, 120, 12287980), new BlockCell(28672010, 140, 12288020)));
        for (int i = 0; i < 40; i++) {
            Vector3d block = new Vector3d(28671990 + i * 0.5, 120 + i * 0.37, 12287980 + i * 0.93);
            Vector3d seen = ship.transformPosition(new Vector3d(block)).sub(camera);
            Vector3f found = hull.blocks().transformPosition(new Vector3f((float) seen.x, (float) seen.y,
                    (float) seen.z));
            assertEquals(block.x - 28672003.0, found.x, 0.01);
            assertEquals(block.y - 131.0, found.y, 0.01);
            assertEquals(block.z - 12287990.0, found.z, 0.01);
        }
        assertEquals(new Vector3f(-13.0f, -11.0f, -10.0f), hull.low());
        assertEquals(new Vector3f(8.0f, 10.0f, 31.0f), hull.high(), "her last blocks count whole");
    }
}

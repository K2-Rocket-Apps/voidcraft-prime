package dev.voidcraft.adapter.vs;

import net.minecraft.world.phys.AABB;
import org.joml.Matrix4dc;

/** Whether somebody stands where a block is about to be put on a ship. */
public final class VsShipObstruction {

    private VsShipObstruction() {
    }

    /**
     * @param shipToWorld the ship's transform
     * @param box a block's box, in her frame
     * @param body a body's box, in the world
     * @return whether the two overlap, as vanilla compares them: with no transform between the two
     */
    static boolean overlaps(Matrix4dc shipToWorld, AABB box, AABB body) {
        return box.intersects(body);
    }
}

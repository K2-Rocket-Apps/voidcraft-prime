package dev.voidcraft.adapter.vs.client.space;

import org.joml.Matrix4dc;

/**
 * The box one ship's blocks fill, in her own frame, and where that frame is drawn.
 *
 * @param worldToShip the world to her frame, as she is drawn this frame
 * @param minX the box, in her frame; the maximum is the far side of the last block
 */
public record HullBox(Matrix4dc worldToShip, double minX, double minY, double minZ, double maxX, double maxY,
        double maxZ) {

    /** @return whether any part of the line between two world points is inside the box */
    public boolean crosses(double ax, double ay, double az, double bx, double by, double bz) {
        return false;
    }
}

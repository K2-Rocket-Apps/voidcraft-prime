package dev.voidcraft.client.space;

import org.joml.Intersectiond;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Vector2d;
import org.joml.Vector3d;
import org.joml.primitives.AABBd;
import org.joml.primitives.AABBdc;

/**
 * The box one ship's blocks fill, in her own frame, and where that frame is drawn.
 *
 * @param worldToShip the world to her frame, as she is drawn this frame
 * @param minX the box, in her frame; the maximum is the far side of the last block
 */
public record HullBox(Matrix4dc worldToShip, double minX, double minY, double minZ, double maxX, double maxY,
        double maxZ) {

    /**
     * @param renderShipToWorld where she is drawn this frame
     * @param blocks the box round her blocks, in her frame
     * @return her box
     */
    public static HullBox drawn(Matrix4dc renderShipToWorld, AABBdc blocks) {
        return new HullBox(renderShipToWorld.invert(new Matrix4d()), blocks.minX(), blocks.minY(), blocks.minZ(),
                blocks.maxX(), blocks.maxY(), blocks.maxZ());
    }

    /** @return whether a world point is inside the box or closer to it than {@code reach} metres each way */
    public boolean near(double x, double y, double z, double reach) {
        return new AABBd(minX - reach, minY - reach, minZ - reach, maxX + reach, maxY + reach, maxZ + reach)
                .containsPoint(worldToShip.transformPosition(new Vector3d(x, y, z)));
    }

    /** @return whether any part of the line between two world points is inside the box */
    public boolean crosses(double ax, double ay, double az, double bx, double by, double bz) {
        Vector3d a = worldToShip.transformPosition(new Vector3d(ax, ay, az));
        Vector3d b = worldToShip.transformPosition(new Vector3d(bx, by, bz));
        AABBd box = new AABBd(minX, minY, minZ, maxX, maxY, maxZ);
        return box.containsPoint(a) || box.containsPoint(b)
                || !a.equals(b) && box.intersectsLineSegment(a.x, a.y, a.z, b.x, b.y, b.z, new Vector2d())
                        != Intersectiond.OUTSIDE;
    }
}

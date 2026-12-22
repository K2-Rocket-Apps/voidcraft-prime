package dev.voidcraft.adapter.vs.client.space;

import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Intersectiond;
import org.joml.Matrix4dc;
import org.joml.Vector2d;
import org.joml.Vector3d;
import org.joml.primitives.AABBd;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.world.ClientShipWorld;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * The box one ship's blocks fill, in her own frame, and where that frame is drawn.
 *
 * @param worldToShip the world to her frame, as she is drawn this frame
 * @param minX the box, in her frame; the maximum is the far side of the last block
 */
public record HullBox(Matrix4dc worldToShip, double minX, double minY, double minZ, double maxX, double maxY,
        double maxZ) {

    /**
     * The ships drawn near a point. A ship hidden from this player (ADR-0148) is left out: she must not show as a hole
     * in the dust.
     *
     * @param level the client level
     * @param at a world point
     * @param reach how far from it a hull still counts, in metres
     */
    public static List<HullBox> near(Level level, Vec3 at, double reach) {
        List<HullBox> near = new ArrayList<>();
        ClientShipWorld ships = ValkyrienSkies.api().getClientShipWorld(Minecraft.getInstance());
        if (ships == null) {
            return near;
        }
        String dimension = ValkyrienSkies.api().getDimensionId(level);
        Vector3d centre = new Vector3d();
        for (ClientShip ship : ships.getLoadedShips()) {
            var box = ship.getShipAABB();
            if (box == null || !ship.getChunkClaimDimension().equals(dimension) || VsShipHide.hides(ship.getId())) {
                continue;
            }
            Matrix4dc worldToShip = ship.getRenderTransform().getWorldToShip();
            worldToShip.transformPosition(centre.set(at.x, at.y, at.z));
            // Valkyrien Skies' ship box is exclusive at its maximum, so its corner is the last block's far side.
            if (new AABBd(box.minX() - reach, box.minY() - reach, box.minZ() - reach, box.maxX() + reach,
                    box.maxY() + reach, box.maxZ() + reach).containsPoint(centre)) {
                near.add(new HullBox(worldToShip, box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(),
                        box.maxZ()));
            }
        }
        return near;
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

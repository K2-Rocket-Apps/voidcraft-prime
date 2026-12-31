package dev.voidcraft.adapter.vs.client.space;

import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.primitives.AABBd;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.world.ClientShipWorld;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/** Enumerates the visible near hulls without passing a ship or its engine-owned bounds to the renderer. */
public final class VsNearHullBoxes {

    private VsNearHullBoxes() {
    }

    /** Builds one client hull from its render transform and exclusive model bounds. */
    @FunctionalInterface
    public interface Factory<T> {
        T box(Matrix4dc worldToShip, double minX, double minY, double minZ, double maxX, double maxY, double maxZ);
    }

    /**
     * The ships drawn near a point. A ship hidden from this player (ADR-0148) is left out: she must not show as a hole
     * in the dust.
     *
     * @param <T> type of client bounds
     * @param factory turns each matching box into client bounds
     * @return the matching hulls
     * @param level the client level
     * @param at a world point
     * @param reach how far from it a hull still counts, in metres
     */
    public static <T> List<T> near(Level level, Vec3 at, double reach, Factory<T> factory) {
        List<T> near = new ArrayList<>();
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
                near.add(factory.box(worldToShip, box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(),
                        box.maxZ()));
            }
        }
        return near;
    }
}

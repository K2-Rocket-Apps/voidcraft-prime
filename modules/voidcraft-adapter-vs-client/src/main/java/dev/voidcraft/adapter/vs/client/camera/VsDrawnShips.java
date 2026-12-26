package dev.voidcraft.adapter.vs.client.camera;

import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4dc;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.world.ClientShipWorld;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/** #518: the loaded ships of a level at their current render transforms, for camera collision. */
public final class VsDrawnShips {

    private VsDrawnShips() {
    }

    /** Looks at drawn ships, one at a time. */
    @FunctionalInterface
    public interface Visitor {

        /** @return true to be shown the next ship */
        boolean visit(Matrix4dc renderShipToWorld, AABB modelBounds, Function<BlockPos, VoxelShape> visualShapes);
    }

    /**
     * Shows a visitor the loaded ships of a level until it has seen enough, but none this player must not see.
     *
     * <p>The public spatial index uses tick bounds. It can exclude a moving hull's interpolated render position, so
     * this enumerates only loaded ships and leaves the visitor to reject each in double-precision model space before
     * reading any blocks.
     *
     * @param level the client level
     * @param visitor what to show them to
     */
    public static void visit(Level level, Visitor visitor) {
        ClientShipWorld ships = ValkyrienSkies.api().getClientShipWorld(Minecraft.getInstance());
        if (ships == null) {
            return;
        }
        // A ship's blocks are stored in the level itself, at her shipyard cells, so one reader serves every ship.
        Function<BlockPos, VoxelShape> shapes = pos -> level.hasChunkAt(pos) ? level.getBlockState(pos)
                .getVisualShape(level, pos, CollisionContext.empty()) : Shapes.empty();
        visit(ships.getLoadedShips(), ValkyrienSkies.api().getDimensionId(level), shapes, visitor);
    }

    static void visit(Iterable<? extends ClientShip> ships, String dimension, Function<BlockPos, VoxelShape> shapes,
            Visitor visitor) {
        for (ClientShip ship : ships) {
            var box = ship.getShipAABB();
            if (box == null || !ship.getChunkClaimDimension().equals(dimension) || VsShipHide.hides(ship.getId())) {
                continue;
            }
            if (!visitor.visit(ship.getRenderTransform().getShipToWorld(),
                    new AABB(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ()), shapes)) {
                return;
            }
        }
    }
}

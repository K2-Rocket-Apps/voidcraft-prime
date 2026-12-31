package dev.voidcraft.adapter.vs;

import dev.voidcraft.domain.gravity.CrewFooting;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Intersectiond;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * Whether somebody stands where a block is about to be put on a ship.
 *
 * <p>Vanilla compares the block's box with each body's. A ship's block is in the shipyard and the body is in the
 * world, so the two never met; Valkyrien Skies repairs that for the player placing the block and for nobody else, and
 * a wall could be built into a crewmate or a mob. This asks the same question where the block really is.
 */
public final class VsShipObstruction {

    /** Valkyrien Skies' own allowance for the player placing: her deck is never quite where a turned box puts it. */
    private static final double ALLOWANCE = 0.1;

    private VsShipObstruction() {
    }

    /**
     * @param level the level
     * @param except whose placing it is, null when nobody is excused
     * @param shape the block's collision shape at its position
     * @return whether that position is on a ship and somebody aboard is in the way
     */
    public static boolean obstructed(Level level, Entity except, VoxelShape shape) {
        if (shape.isEmpty()) {
            return false;
        }
        AABB bounds = shape.bounds();
        Ship ship = ValkyrienSkies.api().getShipManagingBlock(level, BlockPos.containing(bounds.getCenter()));
        if (ship == null) {
            return false;
        }
        // Valkyrien Skies looks for a shipyard box's entities where that box is in the world, which is where a mob is.
        // A player's world position can be hers of a moment ago, metres away at speed: every one is asked.
        List<Entity> bodies = new ArrayList<>(level.getEntities(except, bounds, body -> !(body instanceof Player)));
        bodies.addAll(level.players());
        for (Entity body : bodies) {
            if (body == except || body.isRemoved() || body.isSpectator() || !body.blocksBuilding
                    || except != null && body.isPassengerOfSameVehicle(except)) {
                continue;
            }
            for (AABB box : shape.toAabbs()) {
                if (inTheWay(ship, box, body)) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean inTheWay(Ship ship, AABB box, Entity body) {
        if (body instanceof ServerPlayer player) {
            Optional<CrewFooting> hold = VsHeldCrew.holding(player);
            if (hold.isPresent()) {
                CrewFooting on = hold.orElseThrow();
                if (on.ship() == ship.getId()) {
                    return box.intersects(boxAt(body, VsHeldCrew.feet(on, ship, body)).deflate(ALLOWANCE));
                }
                // The player's upright world box is fictitious on a rolled deck. Bring the neighbouring
                // ship's block into the frame that actually holds their feet.
                Ship carrying = ValkyrienSkies.getShipById(player.level(), on.ship());
                if (carrying != null && ship.getChunkClaimDimension().equals(carrying.getChunkClaimDimension())) {
                    Matrix4d relative = new Matrix4d(carrying.getWorldToShip()).mul(ship.getShipToWorld());
                    return overlaps(relative, box, boxAt(body, VsHeldCrew.feet(on, carrying, body)));
                }
            }
            Optional<ModelPoint> stands = VsEntityDragging.footing(player).filter(on -> on.ship() == ship.getId())
                    .flatMap(CrewFooting::feet);
            return overlaps(ship.getShipToWorld(), box, stands.map(feet -> boxAt(body, ship.getShipToWorld()
                    .transformPosition(new Vector3d(feet.x(), feet.y(), feet.z())))).orElseGet(body::getBoundingBox));
        }
        // A client is not told whether a field holds somebody else: it refuses only when they are in the way whichever
        // it is, and leaves the rest to the server.
        return overlaps(ship.getShipToWorld(), box, body.getBoundingBox())
                && (!(body instanceof Player) || box.intersects(boxAt(body, VsHeldCrew.feet(
                        new CrewFooting(ship.getId(), Optional.empty()), ship, body)).deflate(ALLOWANCE)));
    }

    private static AABB boxAt(Entity body, Vector3d feet) {
        return body.getDimensions(body.getPose()).makeBoundingBox(feet.x, feet.y, feet.z);
    }

    /**
     * @param shipToWorld the ship's transform
     * @param box a block's box, in her frame
     * @param body a body's box, in the world
     * @return whether the two overlap by more than the allowance
     */
    static boolean overlaps(Matrix4dc shipToWorld, AABB box, AABB body) {
        Vector3d centre = shipToWorld.transformPosition(new Vector3d((box.minX + box.maxX) / 2,
                (box.minY + box.maxY) / 2, (box.minZ + box.maxZ) / 2));
        Vector3d x = shipToWorld.transformDirection(new Vector3d(1, 0, 0));
        Vector3d y = shipToWorld.transformDirection(new Vector3d(0, 1, 0));
        Vector3d z = shipToWorld.transformDirection(new Vector3d(0, 0, 1));
        Vector3d half = new Vector3d(box.getXsize() * x.length(), box.getYsize() * y.length(),
                box.getZsize() * z.length()).mul(0.5);
        AABB other = body.deflate(ALLOWANCE);
        return Intersectiond.testObOb(centre, x.normalize(), y.normalize(), z.normalize(), half,
                new Vector3d((other.minX + other.maxX) / 2, (other.minY + other.maxY) / 2,
                        (other.minZ + other.maxZ) / 2),
                new Vector3d(1, 0, 0), new Vector3d(0, 1, 0), new Vector3d(0, 0, 1),
                new Vector3d(other.getXsize(), other.getYsize(), other.getZsize()).mul(0.5));
    }
}

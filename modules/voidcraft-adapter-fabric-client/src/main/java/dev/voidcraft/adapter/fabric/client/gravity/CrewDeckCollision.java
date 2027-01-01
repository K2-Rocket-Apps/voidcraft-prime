package dev.voidcraft.adapter.fabric.client.gravity;

import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.client.gravity.ShipSpaceFooting;
import dev.voidcraft.client.gravity.ShipSpaceObstacles;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.primitives.AABBd;

/**
 * What stops somebody a ship's gravity holds: her own blocks, by Minecraft's own collision where they are stored, and
 * everything else in the world, turned into her frame ({@link ShipSpaceObstacles}), one step at a time by
 * {@link ShipSpaceFooting}. With nothing else about, the answer is Minecraft's alone.
 */
final class CrewDeckCollision {

    /**
     * How somebody moved.
     *
     * @param step how far they went, in her frame
     * @param grounded whether they came down on something
     * @param turnedAside whether something that is not part of her was in the way
     */
    record Moved(Vec3 step, boolean grounded, boolean turnedAside) {
    }

    private CrewDeckCollision() {
    }

    /**
     * What is near somebody, for one tick's movement.
     *
     * @param body who is held
     * @param ship the engine id of the ship holding them
     * @param box their box, in her frame
     * @param reach how far they may move this tick
     * @return what is not part of her
     */
    static ShipSpaceObstacles around(Entity body, long ship, AABB box, double reach) {
        Level level = body.level();
        Optional<Matrix4dc> holder = ClientShips.engine().tickShipToWorld(level, ship);
        if (holder.isEmpty()) {
            return ShipSpaceObstacles.NONE;
        }
        Matrix4dc worldToShip = new Matrix4d(holder.get()).invert();
        AABB inWorld = seen(holder.get(), box.inflate(reach));
        List<ShipSpaceObstacles.Box> boxes = new ArrayList<>();
        // What vanilla's own movement asks the world for.
        for (VoxelShape shape : level.getBlockCollisions(body, inWorld)) {
            shape.toAabbs().forEach(solid -> boxes.add(box(worldToShip, solid)));
        }
        for (VoxelShape shape : level.getEntityCollisions(body, inWorld)) {
            shape.toAabbs().forEach(solid -> boxes.add(box(worldToShip, solid)));
        }
        for (ClientShipEngine.ShipSolid solid : ClientShips.engine().solidsOfOtherShips(level, ship, inWorld)) {
            boxes.add(box(new Matrix4d(worldToShip).mul(solid.shipToWorld()), solid.box()));
        }
        return boxes.isEmpty() ? ShipSpaceObstacles.NONE : new ShipSpaceObstacles(boxes);
    }

    private static ShipSpaceObstacles.Box box(Matrix4dc toShip, AABB at) {
        return ShipSpaceObstacles.Box.seenFrom(toShip, new Vector3d(at.minX, at.minY, at.minZ),
                new Vector3d(at.maxX, at.maxY, at.maxZ));
    }

    private static AABB seen(Matrix4dc to, AABB box) {
        AABBd there = new AABBd(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ).transform(to);
        return new AABB(there.minX, there.minY, there.minZ, there.maxX, there.maxY, there.maxZ);
    }

    /** Whether nothing at all is in a box: vanilla's {@code noCollision}, with the rest of the world counted. */
    static boolean clear(Level level, AABB box, ShipSpaceObstacles obstacles) {
        return level.noCollision(box) && (obstacles.isEmpty() || obstacles.clear(body(box)));
    }

    /**
     * Moves a box, sliding along what it meets and stepping up what is low enough.
     *
     * @param level the level
     * @param box the box, in her frame
     * @param wanted how far it would go
     * @param grounded whether it stood on something before
     * @param obstacles what is near and not part of her
     * @return how it moved
     */
    static Moved move(Level level, AABB box, Vec3 wanted, boolean grounded, ShipSpaceObstacles obstacles) {
        ShipSpaceFooting.Deck deck = (from, by, stood) -> joml(CrewGravityClient.collide(level,
                box.move(from.x(), from.y(), from.z()), new Vec3(by.x(), by.y(), by.z()), stood));
        ShipSpaceFooting.Moved moved = new ShipSpaceFooting(deck, obstacles, CrewGravityClient.STEP_HEIGHT)
                .move(body(box), joml(wanted), grounded);
        Vector3dc step = moved.step();
        return new Moved(new Vec3(step.x(), step.y(), step.z()), moved.grounded(), moved.turnedAside());
    }

    private static Vector3d joml(Vec3 vector) {
        return new Vector3d(vector.x, vector.y, vector.z);
    }

    static ShipSpaceObstacles.Body body(AABB box) {
        Vec3 centre = box.getCenter();
        return new ShipSpaceObstacles.Body(new Vector3d(centre.x, centre.y, centre.z),
                new Vector3d(box.getXsize() / 2, box.getYsize() / 2, box.getZsize() / 2));
    }
}

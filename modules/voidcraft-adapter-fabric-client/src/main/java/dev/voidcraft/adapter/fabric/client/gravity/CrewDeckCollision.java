package dev.voidcraft.adapter.fabric.client.gravity;

import dev.voidcraft.adapter.vs.client.gravity.VsCrewSurroundings;
import dev.voidcraft.client.gravity.ShipSpaceFooting;
import dev.voidcraft.client.gravity.ShipSpaceObstacles;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.joml.Vector3dc;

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
        List<VsCrewSurroundings.Solid> solids = VsCrewSurroundings.around(body, ship, box.inflate(reach));
        if (solids.isEmpty()) {
            return ShipSpaceObstacles.NONE;
        }
        List<ShipSpaceObstacles.Box> boxes = new ArrayList<>(solids.size());
        for (VsCrewSurroundings.Solid solid : solids) {
            AABB at = solid.box();
            boxes.add(ShipSpaceObstacles.Box.seenFrom(solid.toShip(), new Vector3d(at.minX, at.minY, at.minZ),
                    new Vector3d(at.maxX, at.maxY, at.maxZ)));
        }
        return new ShipSpaceObstacles(boxes);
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

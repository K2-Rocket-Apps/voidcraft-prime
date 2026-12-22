package dev.voidcraft.adapter.fabric.client.gravity;

import dev.voidcraft.adapter.vs.client.gravity.VsCrewSurroundings;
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
 * everything else in the world, turned into her frame ({@link ShipSpaceObstacles}). With nothing else about, the
 * answer is Minecraft's alone.
 */
final class CrewDeckCollision {

    /** Two answers closer than this are the same answer. */
    private static final double SAME = 1e-14;
    private static final int ROUNDS = 3;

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
        Moved plain = settle(level, box, wanted, grounded, obstacles);
        if (!plain.turnedAside() || !(grounded || plain.grounded())
                || plain.step().horizontalDistanceSqr() >= wanted.horizontalDistanceSqr() - SAME) {
            return plain;
        }
        // Vanilla's step, over something that is not hers: up, across, and down again.
        Vec3 up = settle(level, box, new Vec3(0, CrewGravityClient.STEP_HEIGHT, 0), false, obstacles).step();
        Vec3 over = up.add(settle(level, box.move(up), new Vec3(wanted.x, 0, wanted.z), false, obstacles).step());
        Moved down = settle(level, box.move(over), new Vec3(0, Math.min(wanted.y, 0) - over.y, 0), false, obstacles);
        return down.grounded() && over.horizontalDistanceSqr() > plain.step().horizontalDistanceSqr() + SAME
                ? new Moved(over.add(down.step()), true, true) : plain;
    }

    private static Moved settle(Level level, AABB box, Vec3 wanted, boolean grounded, ShipSpaceObstacles obstacles) {
        Vec3 step = CrewGravityClient.collide(level, box, wanted, grounded);
        boolean landed = step.y != wanted.y && wanted.y < 0;
        if (obstacles.isEmpty()) {
            return new Moved(step, landed, false);
        }
        boolean aside = false;
        for (int round = 0; round < ROUNDS; round++) {
            ShipSpaceObstacles.Step slid = obstacles.slide(body(box), new Vector3d(step.x, step.y, step.z));
            if (!slid.hit()) {
                return new Moved(step, landed, aside);
            }
            aside = true;
            landed |= slid.standing();
            Vector3dc went = slid.moved();
            Vec3 along = new Vec3(went.x(), went.y(), went.z());
            step = CrewGravityClient.collide(level, box, along, false);
            landed |= step.y != along.y && along.y < 0;
            if (step.distanceToSqr(along) < SAME) {
                return new Moved(step, landed, true);
            }
        }
        // Her wall and the rock never agreed on a way: wedged between the two.
        return new Moved(Vec3.ZERO, landed, true);
    }

    static ShipSpaceObstacles.Body body(AABB box) {
        Vec3 centre = box.getCenter();
        return new ShipSpaceObstacles.Body(new Vector3d(centre.x, centre.y, centre.z),
                new Vector3d(box.getXsize() / 2, box.getYsize() / 2, box.getZsize() / 2));
    }
}

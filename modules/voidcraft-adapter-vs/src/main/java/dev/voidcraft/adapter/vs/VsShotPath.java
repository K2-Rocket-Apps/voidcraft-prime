package dev.voidcraft.adapter.vs;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.primitives.AABBd;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * Where a shot has been in the frames of the ships around it, so a ship under way cannot step a wall over it.
 *
 * <p>Each tick a shot asks what lies between where it is and where it will be, and Valkyrien Skies answers with the
 * ships as they lie at that moment. Before it asks again they have moved. An arrow shot aft at 40 m/s is asked about
 * one block of every three it covers over the deck; the other two pass under it unasked, and a wall one block thick
 * can be among them. This asks about those too: from where the shot last was in her frame to where it is in it now.
 *
 * <p>One a projectile, on the thread that ticks it.
 */
public final class VsShotPath {

    /** A projectile that remembers its path. */
    public interface Shot {

        /** @return its path */
        VsShotPath voidcraft$path();
    }

    /**
     * A ship as the shot meets her.
     *
     * @param ship her engine id
     * @param shipToWorld her transform now
     */
    record Hull(long ship, Matrix4dc shipToWorld) {
    }

    /**
     * What a shot ran into while the ship moved.
     *
     * @param from where it was over her deck when it was last asked about, in the world of now
     * @param block the block, at the world point of now
     */
    record Struck(Vec3 from, BlockHitResult block) {
    }

    /** How far round a shot ships are remembered: farther than any of them flies in a tick. */
    private static final double REACH = 20;
    /** A shot found elsewhere than it was last seen going was put there: nothing is known of the way between. */
    private static final double SAME_PLACE = 1e-3;

    private Vec3 reached = Vec3.ZERO;
    private Map<Long, Vector3d> aboard = Map.of();

    /**
     * What a projectile meets on its way this tick.
     *
     * @param level the level
     * @param way its way this tick
     * @param shot the projectile
     * @param now asks about the ships as they lie now
     * @return what it hits
     */
    public static BlockHitResult clip(Level level, ClipContext way, Entity shot, Supplier<BlockHitResult> now) {
        if (!(shot instanceof Shot remembering)) {
            return now.get();
        }
        VsShotPath path = remembering.voidcraft$path();
        List<Hull> hulls = around(level, way);
        Optional<Struck> struck = path.steppedOver(hulls, way.getFrom(), (from, to) -> level.clip(
                new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, shot)));
        path.seen(hulls, way.getTo());
        if (struck.isEmpty()) {
            return now.get();
        }
        // Carried on with her to where it met the wall from, so that it sticks in the face it hit.
        shot.setPos(struck.get().from());
        return struck.get().block();
    }

    private static List<Hull> around(Level level, ClipContext way) {
        AABB near = new AABB(way.getFrom(), way.getTo()).inflate(REACH);
        List<Hull> hulls = new ArrayList<>();
        for (Ship ship : ValkyrienSkies.getShipsIntersecting(level,
                new AABBd(near.minX, near.minY, near.minZ, near.maxX, near.maxY, near.maxZ))) {
            // The transform Valkyrien Skies' own ray meets her in, on either side.
            hulls.add(new Hull(ship.getId(), new Matrix4d(ship instanceof ClientShip client
                    ? client.getRenderTransform().getShipToWorld() : ship.getShipToWorld())));
        }
        return hulls;
    }

    /**
     * @param hulls the ships around the shot, as they lie now
     * @param at where the shot is now
     * @param blocks what lies between two points of the shipyard
     * @return the first block a ship stepped over it since it was last asked about, empty when none
     */
    Optional<Struck> steppedOver(List<Hull> hulls, Vec3 at, BiFunction<Vec3, Vec3, BlockHitResult> blocks) {
        if (at.distanceToSqr(reached) > SAME_PLACE * SAME_PLACE) {
            return Optional.empty();
        }
        Struck first = null;
        double nearest = Double.MAX_VALUE;
        for (Hull hull : hulls) {
            Vector3d was = aboard.get(hull.ship());
            if (was == null) {
                continue;
            }
            Vector3d is = new Matrix4d(hull.shipToWorld()).invert().transformPosition(new Vector3d(at.x, at.y, at.z));
            if (was.distanceSquared(is) < SAME_PLACE * SAME_PLACE) {
                continue;
            }
            Vec3 start = new Vec3(was.x, was.y, was.z);
            BlockHitResult hit = blocks.apply(start, new Vec3(is.x, is.y, is.z));
            double far = hit.getLocation().distanceToSqr(start);
            if (hit.getType() != HitResult.Type.MISS && far < nearest) {
                nearest = far;
                first = new Struck(world(hull, start), new BlockHitResult(world(hull, hit.getLocation()),
                        hit.getDirection(), hit.getBlockPos(), hit.isInside()));
            }
        }
        return Optional.ofNullable(first);
    }

    /**
     * @param hulls the ships around the shot, as they lie now
     * @param to where it is asked about to
     */
    void seen(List<Hull> hulls, Vec3 to) {
        reached = to;
        Map<Long, Vector3d> now = new HashMap<>();
        for (Hull hull : hulls) {
            now.put(hull.ship(), new Matrix4d(hull.shipToWorld()).invert()
                    .transformPosition(new Vector3d(to.x, to.y, to.z)));
        }
        aboard = now;
    }

    private static Vec3 world(Hull hull, Vec3 local) {
        Vector3d at = hull.shipToWorld().transformPosition(new Vector3d(local.x, local.y, local.z));
        return new Vec3(at.x, at.y, at.z);
    }
}

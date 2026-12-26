package dev.voidcraft.adapter.vs;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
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
 * What a shot meets on its way past the ships around it, each of them flying on meanwhile.
 *
 * <p>Each tick a shot asks what lies between where it is and where it will be. Valkyrien Skies answers with the ships
 * lying still, and before the shot asks again they have moved. An arrow shot aft at 40 m/s is asked about one block of
 * every three it covers over the deck, so it can fly through a wall one block thick; at 100 m/s it is asked about the
 * two blocks ahead of whoever shot it, and sticks in the wall behind them. This asks each ship about the way the shot
 * takes over her, from where she was last asked about to where it will be over her next.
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
     * @param now her transform to the world
     * @param next what it will be a tick from now
     */
    record Hull(long ship, Matrix4dc now, Matrix4dc next) {
    }

    /**
     * What a shot meets.
     *
     * @param from where it sets out from, in the world of now: over a ship, where she was last asked about
     * @param block the block, at the world point of now
     */
    record Met(Vec3 from, BlockHitResult block) {
    }

    /** How far round a shot ships are asked, and the farthest one is taken to fly in a tick: beyond it she jumped. */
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
     * @param asked what is asked otherwise
     * @return what it hits
     */
    public static BlockHitResult clip(Level level, ClipContext way, Entity shot, Supplier<BlockHitResult> asked) {
        List<Hull> hulls = shot instanceof Shot ? around(level, way) : List.of();
        if (hulls.isEmpty()) {
            return asked.get();
        }
        WorldBlocks blocks = new WorldBlocks(level);
        Met met = ((Shot) shot).voidcraft$path().meets(hulls, way.getFrom(), way.getTo(), blocks.clip(way),
                (from, to) -> blocks.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, shot)));
        if (!met.from().equals(way.getFrom())) {
            // Carried on with her to where it met the wall from, so that it sticks in the face it hit.
            shot.setPos(met.from());
        }
        return met.block();
    }

    private static List<Hull> around(Level level, ClipContext way) {
        AABB near = new AABB(way.getFrom(), way.getTo()).inflate(REACH);
        List<Hull> hulls = new ArrayList<>();
        for (Ship ship : ValkyrienSkies.getShipsIntersecting(level,
                new AABBd(near.minX, near.minY, near.minZ, near.maxX, near.maxY, near.maxZ))) {
            Matrix4d step = new Matrix4d(ship.getShipToWorld())
                    .mul(new Matrix4d(ship.getPrevTickTransform().getShipToWorld()).invert());
            // The transform Valkyrien Skies' own ray meets her in, on either side.
            Matrix4d now = new Matrix4d(ship instanceof ClientShip client ? client.getRenderTransform().getShipToWorld()
                    : ship.getShipToWorld());
            hulls.add(new Hull(ship.getId(), now, step.mul(now)));
        }
        return hulls;
    }

    /**
     * @param hulls the ships around the shot
     * @param at where the shot is now
     * @param to where it will be a tick from now
     * @param world what it meets of the world itself on the way
     * @param yard what lies between two points of the shipyard
     * @return what it meets first
     */
    Met meets(List<Hull> hulls, Vec3 at, Vec3 to, BlockHitResult world, BiFunction<Vec3, Vec3, BlockHitResult> yard) {
        boolean followed = at.distanceToSqr(reached) < SAME_PLACE * SAME_PLACE;
        Map<Long, Vector3d> asked = new HashMap<>();
        Met first = new Met(at, world);
        double soonest = world.getType() == HitResult.Type.MISS ? Double.MAX_VALUE : share(at, world.getLocation(), to);
        for (Hull hull : hulls) {
            Vector3d is = local(hull.now(), at);
            Vector3d was = followed ? aboard.getOrDefault(hull.ship(), is) : is;
            Vec3 start = vec(was.distance(is) < REACH ? was : is);
            Vector3d still = local(hull.now(), to);
            Vector3d moving = local(hull.next(), to);
            Vector3d end = moving.distance(still) < REACH ? moving : still;
            asked.put(hull.ship(), end);
            if (start.distanceToSqr(vec(end)) == 0) {
                continue;
            }
            BlockHitResult hit = yard.apply(start, vec(end));
            double soon = share(start, hit.getLocation(), vec(end));
            if (hit.getType() != HitResult.Type.MISS && soon < soonest) {
                soonest = soon;
                first = new Met(was.distance(is) < SAME_PLACE ? at : world(hull, start), new BlockHitResult(
                        world(hull, hit.getLocation()), hit.getDirection(), hit.getBlockPos(), hit.isInside()));
            }
        }
        reached = to;
        aboard = asked;
        return first;
    }

    /** @return how much of its way a shot has behind it at a point of it */
    private static double share(Vec3 from, Vec3 at, Vec3 to) {
        return Math.sqrt(from.distanceToSqr(at) / from.distanceToSqr(to));
    }

    private static Vector3d local(Matrix4dc shipToWorld, Vec3 world) {
        return new Matrix4d(shipToWorld).invert().transformPosition(new Vector3d(world.x, world.y, world.z));
    }

    private static Vec3 world(Hull hull, Vec3 local) {
        return vec(hull.now().transformPosition(new Vector3d(local.x, local.y, local.z)));
    }

    private static Vec3 vec(Vector3d at) {
        return new Vec3(at.x, at.y, at.z);
    }

    /** The level's blocks where they are stored: its own ray also asks every ship, lying still. */
    private record WorldBlocks(Level level) implements BlockGetter {

        @Override
        public BlockEntity getBlockEntity(BlockPos at) {
            return level.getBlockEntity(at);
        }

        @Override
        public BlockState getBlockState(BlockPos at) {
            return level.getBlockState(at);
        }

        @Override
        public FluidState getFluidState(BlockPos at) {
            return level.getFluidState(at);
        }

        @Override
        public int getHeight() {
            return level.getHeight();
        }

        @Override
        public int getMinBuildHeight() {
            return level.getMinBuildHeight();
        }
    }
}

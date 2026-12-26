package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.vs.VsShotPath.Hull;
import dev.voidcraft.adapter.vs.VsShotPath.Met;
import java.util.List;
import java.util.Optional;
import java.util.function.IntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/**
 * A shot flown tick by tick over the deck of a ship under way, between a wall ahead of whoever shot it and one astern,
 * each one block thick.
 */
class VsShotPathTest {

    private static final double YARD = 28_000_000;
    /** An arrow's own speed over the deck, blocks a tick. */
    private static final double ARROW = 3;
    /** From whoever shoots to the face of either wall. */
    private static final double AWAY = 5;

    @Test
    void anArrowShotAftMeetsTheWallAsternHoweverFastSheFlies() {
        for (int speed : new int[] {40, 0, 10, 60, 100, 200}) {
            IntFunction<Matrix4d> flight = tick -> ship(tick * speed / 20.0, 0);
            for (int start = 0; start < 60; start++) {
                meetsTheWall(flight, -1, start * 0.05, speed + " m/s from " + start * 0.05);
            }
        }
    }

    @Test
    void oneShotAheadMeetsTheWallAhead() {
        for (int speed : new int[] {0, 40, 100}) {
            IntFunction<Matrix4d> flight = tick -> ship(tick * speed / 20.0, 0);
            for (int start = 0; start < 60; start++) {
                meetsTheWall(flight, 1, start * 0.05, speed + " m/s from " + start * 0.05);
            }
        }
    }

    @Test
    void norDoesItMatterThatSheTurnsOrSpeedsUpOrThatTheServerStalls() {
        for (int start = 0; start < 60; start++) {
            meetsTheWall(tick -> ship(tick * 2, 0.05 * tick), -1, start * 0.05, "turning, from " + start * 0.05);
            meetsTheWall(tick -> ship(0.2 * tick * tick, 0), -1, start * 0.05, "speeding up, from " + start * 0.05);
            meetsTheWall(tick -> ship(2 * (tick < 2 ? tick : tick + 3), 0), -1, start * 0.05,
                    "three ticks of hers at once, from " + start * 0.05);
        }
    }

    @Test
    void theWorldBesideHerStopsItToo() {
        VsShotPath path = new VsShotPath();
        Vec3 at = new Vec3(120, 80, -40);
        BlockHitResult rock = new BlockHitResult(at.add(1, 0, 0), Direction.WEST, BlockPos.ZERO, false);
        Hull hull = new Hull(7, ship(0, 0), ship(0, 0));
        assertEquals(rock, path.meets(List.of(hull), at, at.add(9, 0, 0), rock, VsShotPathTest::clip).block(),
                "nearer than her wall");
        BlockHitResult far = new BlockHitResult(at.add(8, 0, 0), Direction.WEST, BlockPos.ZERO, false);
        assertEquals(at.x + AWAY, path.meets(List.of(hull), at, at.add(9, 0, 0), far, VsShotPathTest::clip).block()
                .getLocation().x, 0.01, "behind her wall");
    }

    @Test
    void nothingIsAskedAboutTheWayToWhereItWasPutOrWhereSheJumped() {
        VsShotPath path = new VsShotPath();
        Vec3 at = new Vec3(120, 80, -40);
        Hull here = new Hull(7, ship(0, 0), ship(0, 0));
        path.meets(List.of(here), at, at, miss(at), VsShotPathTest::clip);
        Vec3 there = at.add(-9, 0, 0);
        assertEquals(HitResult.Type.MISS, path.meets(List.of(here), there, there.add(-1, 0, 0),
                miss(there), VsShotPathTest::clip).block().getType(), "it was put behind her wall");
        Vec3 on = there.add(-1, 0, 0);
        Hull jumped = new Hull(7, ship(-500, 0), ship(-1000, 0));
        assertEquals(HitResult.Type.MISS, path.meets(List.of(jumped), on, on.add(-1, 0, 0), miss(on),
                VsShotPathTest::clip).block().getType(), "she jumped, and will not again");
    }

    private static void meetsTheWall(IntFunction<Matrix4d> flight, int way, double start, String what) {
        Optional<Vec3> met = fly(flight, way, start);
        assertTrue(met.isPresent(), "through the wall: " + what);
        assertEquals(YARD + way * AWAY, met.get().x, 0.01, what);
    }

    /** @return where in her frame it hit, empty when it flew through */
    private static Optional<Vec3> fly(IntFunction<Matrix4d> flight, int way, double start) {
        VsShotPath path = new VsShotPath();
        Vec3 from = new Vec3(YARD + way * start, 65, 0);
        Vec3 at = world(flight.apply(0), from);
        // Let fly over the deck, with her motion where it was shot from.
        Vec3 step = world(flight.apply(1), from.add(way * ARROW, 0, 0)).subtract(at);
        Matrix4d before = flight.apply(-1);
        for (int tick = 0; tick < 20; tick++) {
            Matrix4d now = flight.apply(tick);
            Matrix4d next = new Matrix4d(now).mul(new Matrix4d(before).invert()).mul(now);
            Met met = path.meets(List.of(new Hull(7, now, next)), at, at.add(step), miss(at.add(step)),
                    VsShotPathTest::clip);
            if (met.block().getType() != HitResult.Type.MISS) {
                Vec3 hit = yard(now, met.block().getLocation());
                assertTrue((hit.x - yard(now, met.from()).x) * way > -1e-6, "in the wrong face");
                return Optional.of(hit);
            }
            before = now;
            at = at.add(step);
        }
        return Optional.empty();
    }

    private static BlockHitResult clip(Vec3 from, Vec3 to) {
        BlockHitResult first = miss(to);
        for (double x : new double[] {YARD - AWAY - 1, YARD + AWAY}) {
            AABB wall = new AABB(x, 60, -20, x + 1, 70, 20);
            // Vanilla answers a ray that starts in a block with the block, at its start.
            Optional<Vec3> hit = wall.contains(from.add(to.subtract(from).normalize().scale(0.001)))
                    ? Optional.of(from) : wall.clip(from, to);
            if (hit.isPresent() && (first.getType() == HitResult.Type.MISS
                    || hit.get().distanceToSqr(from) < first.getLocation().distanceToSqr(from))) {
                first = new BlockHitResult(hit.get(), Direction.EAST, BlockPos.containing(hit.get()), false);
            }
        }
        return first;
    }

    private static BlockHitResult miss(Vec3 to) {
        return BlockHitResult.miss(to, Direction.EAST, BlockPos.containing(to));
    }

    private static Matrix4d ship(double flown, double turned) {
        return new Matrix4d().translate(120 + flown, 80, -40).rotateY(turned).translate(-YARD, -65, 0);
    }

    private static Vec3 world(Matrix4d ship, Vec3 local) {
        Vector3d at = ship.transformPosition(new Vector3d(local.x, local.y, local.z));
        return new Vec3(at.x, at.y, at.z);
    }

    private static Vec3 yard(Matrix4d ship, Vec3 world) {
        Vector3d at = new Matrix4d(ship).invert().transformPosition(new Vector3d(world.x, world.y, world.z));
        return new Vec3(at.x, at.y, at.z);
    }
}

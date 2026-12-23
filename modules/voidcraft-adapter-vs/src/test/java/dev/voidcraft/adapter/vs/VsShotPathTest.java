package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.vs.VsShotPath.Hull;
import dev.voidcraft.adapter.vs.VsShotPath.Struck;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** A shot flown tick by tick against a wall one block thick, six blocks away on a ship under way. */
class VsShotPathTest {

    private static final double YARD = 28_000_000;
    /** An arrow's own speed over the deck, blocks a tick. */
    private static final double ARROW = 3;

    @Test
    void anArrowShotAftMeetsTheWallHoweverFastSheFlies() {
        for (int speed : new int[] {40, 0, 10, 60, 100, 200}) {
            for (int start = 0; start < 60; start++) {
                Optional<Vec3> hit = fly(speed, -1, start * 0.05);
                assertTrue(hit.isPresent(), "through the wall at " + speed + " m/s, let fly at " + start * 0.05);
                // Its forward face, in her frame.
                assertEquals(YARD - 5, hit.get().x, 0.01, speed + " m/s from " + start * 0.05);
            }
        }
    }

    @Test
    void oneShotAheadMeetsTheWallAheadOnce() {
        for (int speed : new int[] {0, 40, 100}) {
            for (int start = 0; start < 60; start++) {
                Optional<Vec3> hit = fly(speed, 1, start * 0.05);
                assertEquals(YARD + 5, hit.orElseThrow().x, 0.01, speed + " m/s from " + start * 0.05);
            }
        }
    }

    @Test
    void aShotThatWasPutElsewhereIsNotAskedAboutTheWayThere() {
        VsShotPath path = new VsShotPath();
        List<Hull> before = List.of(new Hull(7, ship(0)));
        path.seen(before, world(before.get(0), new Vec3(YARD, 65, 0)));
        List<Hull> after = List.of(new Hull(7, ship(2)));
        assertEquals(Optional.empty(), path.steppedOver(after, world(after.get(0), new Vec3(YARD - 9, 65, 0)),
                VsShotPathTest::clip));
    }

    /** @return where in her frame it hit, empty when it flew through */
    private static Optional<Vec3> fly(int metresASecond, int way, double start) {
        double perTick = metresASecond / 20.0;
        VsShotPath path = new VsShotPath();
        Vec3 at = world(new Hull(7, ship(0)), new Vec3(YARD + way * start, 65, 0));
        Vec3 step = new Vec3(way * ARROW + perTick, 0, 0);
        for (int tick = 0; tick < 12; tick++) {
            Hull hull = new Hull(7, ship(tick * perTick));
            Optional<Struck> struck = path.steppedOver(List.of(hull), at, VsShotPathTest::clip);
            path.seen(List.of(hull), at.add(step));
            // What Valkyrien Skies answers: the way this tick, with the ship as she lies now.
            Vec3 from = yard(hull, at);
            BlockHitResult now = clip(from, yard(hull, at.add(step)));
            if (struck.isPresent()) {
                Vec3 met = yard(hull, struck.get().block().getLocation());
                assertTrue((met.x - yard(hull, struck.get().from()).x) * way > -1e-6, "stuck in the wrong face");
                return Optional.of(met);
            }
            if (now.getType() != BlockHitResult.Type.MISS) {
                return Optional.of(now.getLocation());
            }
            at = at.add(step);
        }
        return Optional.empty();
    }

    /** One wall a block thick, five to six blocks off, ahead and astern. */
    private static BlockHitResult clip(Vec3 from, Vec3 to) {
        double face = to.x < from.x ? YARD - 5 : YARD + 5;
        AABB wall = to.x < from.x ? new AABB(face - 1, 64, -2, face, 68, 2) : new AABB(face, 64, -2, face + 1, 68, 2);
        // Vanilla answers a ray that starts in a block with the block, at its start.
        if (wall.contains(from.add(to.subtract(from).normalize().scale(0.001)))) {
            return new BlockHitResult(from, Direction.WEST, BlockPos.containing(from), true);
        }
        return wall.clip(from, to).map(hit -> new BlockHitResult(hit, Direction.EAST, BlockPos.containing(hit), false))
                .orElseGet(() -> BlockHitResult.miss(to, Direction.EAST, BlockPos.containing(to)));
    }

    private static Matrix4d ship(double flown) {
        return new Matrix4d().translate(120 + flown, 80, -40).translate(-YARD, -65, 0);
    }

    private static Vec3 world(Hull hull, Vec3 local) {
        Vector3d at = hull.shipToWorld().transformPosition(new Vector3d(local.x, local.y, local.z));
        return new Vec3(at.x, at.y, at.z);
    }

    private static Vec3 yard(Hull hull, Vec3 world) {
        Vector3d at = new Matrix4d(hull.shipToWorld()).invert().transformPosition(
                new Vector3d(world.x, world.y, world.z));
        return new Vec3(at.x, at.y, at.z);
    }
}

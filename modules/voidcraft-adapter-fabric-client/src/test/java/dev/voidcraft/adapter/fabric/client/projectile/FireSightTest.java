package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** A flank one block thick at z 0 in the far place ships are kept in, struck aslant from in front of it. */
class FireSightTest {

    private static final int FAR = -28_669_958;
    private static final double REACH = 5.6;
    private static final Vector3d STRIKE = at(2, 1.5, -5);
    private static final Vector3d HULL = at(0, 0, 0.5);
    private static final Predicate<BlockPos> WHOLE = cell -> cell.getZ() == 0;
    private static final Predicate<BlockPos> HOLED = WHOLE.and(
            cell -> Math.abs(cell.getX() - FAR) > 3 || Math.abs(cell.getY()) > 3);

    private static Vector3d at(double x, double y, double z) {
        return new Vector3d(FAR + x, y, z);
    }

    private static double share(Vector3d eye, Predicate<BlockPos> blocks) {
        return FireSight.share(eye, STRIKE, HULL, REACH, blocks);
    }

    @Test
    void fromOutsideAllOfItIsSeen() {
        assertEquals(1.0, share(at(-9, 3, -9), WHOLE), 1e-9);
        assertEquals(1.0, share(at(-9, 3, -9), cell -> false), 1e-9);
    }

    /** The corridor behind the plating, beside the hole and not: no wall of hers is lit through her plating. */
    @Test
    void behindWholePlatingNoneIs() {
        assertEquals(0.0, share(at(12, 0, 3.9), WHOLE), 1e-9);
        assertEquals(0.0, share(at(0, 0, 6), WHOLE), 1e-9);
        assertEquals(0.0, share(at(20, 0, 2), HOLED), 1e-9, "far along the corridor the hole is out of sight");
    }

    @Test
    void throughTheHoleItIs() {
        assertEquals(1.0, share(at(0, 0, 6), HOLED), 1e-9);
        double aside = share(at(8, 0, 4), HOLED);
        assertTrue(aside > 0.0 && aside < 1.0, "part of it: " + aside);
    }

    /** A camera clipped into her plating stands in that block, which hides nothing from it. */
    @Test
    void theBlockTheEyeIsInHidesNothing() {
        assertEquals(1.0, share(at(4.5, 0.5, 0.5), WHOLE.and(cell -> cell.getX() == FAR + 4)), 1e-9);
        assertEquals(0.0, share(at(4.5, 0, 1.5), WHOLE.or(cell -> cell.getZ() == 1)), 1e-9);
    }

    /** She is kept far from where she is seen, turned and moved: the camera is asked about where her blocks are. */
    @Test
    void theEyeIsTakenToWhereHerBlocksAreKept() {
        Matrix4d place = new Matrix4d().translate(120.5, 90.25, -340.75).rotateY(1.1).rotateX(0.3)
                .translate(-FAR, -128.0, -12_290_047.0);
        Matrix4d kept = new Matrix4d(place);
        Vector3d inside = new Vector3d(FAR + 3.25, 130.5, 12_290_049.75);
        Vector3d seen = place.transformPosition(new Vector3d(inside));
        assertEquals(0.0, FireSight.eye(place, new Vec3(seen.x, seen.y, seen.z)).distance(inside), 1e-6);
        assertEquals(kept, place, "her own place is left as it was");
    }

    /** Nobody that far off sees her inside, and the walk there would be long. */
    @Test
    void fromFarOffNothingIsAsked() {
        assertEquals(1.0, share(at(0, 0, 300), cell -> {
            throw new AssertionError("asked about " + cell);
        }), 1e-9);
    }
}

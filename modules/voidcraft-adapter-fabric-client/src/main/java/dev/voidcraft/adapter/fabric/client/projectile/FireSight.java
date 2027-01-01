package dev.voidcraft.adapter.fabric.client.projectile;

import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * How much of a burst's fire an eye can see past the struck ship's own blocks. What an eye inside her sees is lit by it
 * only so far: her plating and her walls keep its light out, and a hole lets it in.
 */
final class FireSight {

    /** The farthest an eye is asked about, metres: from beyond it nothing inside her is seen lit. */
    static final double FARTHEST = 96.0;

    private FireSight() { }

    /**
     * @param eye the eye, in her own space
     * @param strike where the round met the shield, in her space
     * @param hull where the rest of it met her hull, in her space
     * @param reach how far the burst reaches, metres
     * @param solid whether a block of hers lets no light through
     * @return 0 when all of it is hidden, 1 when none is or the eye is far off
     */
    static double share(Vector3d eye, Vector3d strike, Vector3d hull, double reach, Predicate<BlockPos> solid) {
        if (eye.distance(hull) > FARTHEST) {
            return 1.0;
        }
        Vector3d way = new Vector3d(hull).sub(strike).normalize();
        Vector3d across = new Vector3d(way).cross(0.0, 1.0, 0.0137).normalize();
        Vector3d up = new Vector3d(way).cross(across);
        // The fire stands off the plating it struck: its middle, and four places round it.
        Vector3d fire = new Vector3d(hull).fma(-0.35 * reach, way);
        double side = 0.4 * reach;
        int seen = 0;
        seen += clear(eye, fire, solid);
        seen += clear(eye, new Vector3d(fire).fma(side, across), solid);
        seen += clear(eye, new Vector3d(fire).fma(-side, across), solid);
        seen += clear(eye, new Vector3d(fire).fma(side, up), solid);
        seen += clear(eye, new Vector3d(fire).fma(-side, up), solid);
        return seen / 5.0;
    }

    private static int clear(Vector3d eye, Vector3d fire, Predicate<BlockPos> solid) {
        return BlockGetter.traverseBlocks(new Vec3(eye.x, eye.y, eye.z), new Vec3(fire.x, fire.y, fire.z), solid,
                (test, cell) -> test.test(cell) ? 0 : null, test -> 1);
    }
}

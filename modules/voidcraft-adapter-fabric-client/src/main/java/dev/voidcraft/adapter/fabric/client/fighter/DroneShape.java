package dev.voidcraft.adapter.fabric.client.fighter;

import dev.voidcraft.model.fighter.FighterActivity;
import dev.voidcraft.model.fighter.FighterMath;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;

/** The drone: a flat-sided dart about 10 m long and wide, so its heading and bank can be read from a distance. */
final class DroneShape {

    private static final WorldVector SUN = FighterMath.unit(new WorldVector(0.5, 0.8, -0.35));

    /** Each face: three corners and how much of its kind's colour it takes (0 dark hull, 1 paint). One side only. */
    private static final double[][] HALF = {
        // The body: nose, shoulder, spine, belly and tail.
        {0, 0, 6, 1.3, 0, 0.5, 0, 1.0, -0.5, 0},
        {0, 0, 6, 0, -0.7, 0, 1.3, 0, 0.5, 0},
        {0, 1.0, -0.5, 1.3, 0, 0.5, 1.2, 0.2, -4, 0},
        {0, 1.0, -0.5, 1.2, 0.2, -4, 0, 0.9, -4, 0},
        {0, -0.7, 0, 1.2, 0.2, -4, 1.3, 0, 0.5, 0},
        {0, -0.7, 0, 0, -0.5, -4, 1.2, 0.2, -4, 0},
        {0, 0.9, -4, 1.2, 0.2, -4, 0, -0.5, -4, 0.2},
        // The wing, swept forward, painted.
        {1.2, 0.15, 1, 5.4, -0.5, 2.2, 1.2, 0.3, -3.4, 1},
        {5.4, -0.5, 2.2, 5.2, -0.5, -1.6, 1.2, 0.3, -3.4, 1},
        {1.2, -0.1, 1, 1.2, 0, -3.4, 5.4, -0.55, 2.2, 0.35},
        {5.4, -0.55, 2.2, 1.2, 0, -3.4, 5.2, -0.55, -1.6, 0.35},
        // The gun at its tip and the fin.
        {5.2, -0.8, 4.4, 5.6, -0.3, -1.8, 5.0, -0.3, -1.8, 0.1},
        {5.2, -0.8, 4.4, 5.3, -0.9, -1.8, 5.6, -0.3, -1.8, 0.1},
        {0.9, 0.5, -1.6, 1.9, 2.5, -4.6, 1.1, 0.4, -4, 1},
    };

    private DroneShape() {
    }

    static int colour(FighterActivity kind) {
        return switch (kind) {
            case ROOKIE -> 0x52E0B0;
            case VETERAN -> 0xFF5A48;
            case ACE -> 0xC77BFF;
            default -> 0xFFA640;
        };
    }

    static void draw(FighterDraw draw, FighterSky.Shown drone) {
        int paint = colour(drone.kind());
        for (double[] f : HALF) {
            for (int side = -1; side <= 1; side += 2) {
                ModelVector a = new ModelVector(f[0] * side, f[1], f[2]);
                ModelVector b = new ModelVector(f[3] * side, f[4], f[5]);
                ModelVector c = new ModelVector(f[6] * side, f[7], f[8]);
                WorldVector normal = FighterMath.unit(drone.attitude().rotate(
                        b.minus(a).cross(c.minus(a)).scaled(side)));
                double light = 0.38 + 0.62 * Math.abs(normal.dot(SUN)) * (normal.dot(SUN) > 0 ? 1 : 0.35);
                int rgb = lit(paint, f[9], light);
                WorldPoint at = drone.at();
                WorldPoint p = at.plus(drone.attitude().rotate(a));
                WorldPoint q = at.plus(drone.attitude().rotate(b));
                WorldPoint r = at.plus(drone.attitude().rotate(c));
                draw.quad(p, q, r, r, rgb, 1);
            }
        }
    }

    private static int lit(int paint, double share, double light) {
        int result = 0;
        for (int shift = 16; shift >= 0; shift -= 8) {
            double hull = shift == 0 ? 0x78 : 0x6A;
            double value = (hull + ((paint >> shift & 255) - hull) * share) * light;
            result |= (int) FighterMath.clamp(value, 0, 255) << shift;
        }
        return result;
    }
}

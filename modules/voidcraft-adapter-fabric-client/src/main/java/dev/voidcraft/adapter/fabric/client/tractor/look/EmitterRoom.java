package dev.voidcraft.adapter.fabric.client.tractor.look;

import org.joml.Matrix4f;
import org.joml.Quaternionf;

/** Where and how large an emitter stands: its class's width, or less where the hull leaves less room. Pure. */
final class EmitterRoom {

    /** Blocks wide, by class: light, standard, capital, supercapital, strategic. */
    private static final double[] WIDTHS = {2.0, 4.0, 5.0, 6.0, 7.0};
    /** Metres within which one that is 4 wide is drawn whole, and within which in its second level. */
    private static final double WHOLE = 24.0;
    private static final double SECOND = 96.0;

    private EmitterRoom() {
    }

    /** The hull round an emitter's block, along its own two sides and its facing. */
    interface Hull {

        /** @return whether a block stands there; the emitter's own is 0, 0, 0 and up is where it faces */
        boolean at(int across, int along, int up);
    }

    /**
     * @param grade its class, 0 to 4
     * @param hull what stands round it
     * @return how many blocks wide it is drawn
     */
    static double width(int grade, Hull hull) {
        double wanted = WIDTHS[Math.max(0, Math.min(WIDTHS.length - 1, grade))];
        for (int ring = 1; ring <= 3; ring++) {
            // What its foot covers of the next ring of blocks round it.
            if (wanted <= 2.0 * ring - 1.0) {
                break;
            }
            if (!free(hull, ring)) {
                return Math.min(wanted, 2.0 * ring - 1.0);
            }
        }
        return wanted;
    }

    private static boolean free(Hull hull, int ring) {
        for (int i = -ring; i <= ring; i++) {
            for (int j = -ring; j <= ring; j++) {
                if (Math.max(Math.abs(i), Math.abs(j)) == ring && (hull.at(i, j, 0) || !hull.at(i, j, -1))) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * @param x where its block faces
     * @param y where its block faces
     * @param z where its block faces
     * @param width how many blocks wide it is
     * @return from the emitter's own measure to its block's: it stands on the side its block is fixed by
     */
    static Matrix4f stand(int x, int y, int z, double width) {
        Quaternionf turn = y < 0 ? new Quaternionf().rotateX((float) Math.PI)
                : new Quaternionf().rotationTo(0.0f, 1.0f, 0.0f, x, y, z);
        return new Matrix4f().translation(0.5f - 0.5f * x, 0.5f - 0.5f * y, 0.5f - 0.5f * z).rotate(turn)
                .scale((float) width);
    }

    /** @return which level of its model to draw, 0 the finest */
    static int level(double metres, double width) {
        double like = metres * 4.0 / Math.max(1.0, width);
        return like < WHOLE ? 0 : like < SECOND ? 1 : 2;
    }
}

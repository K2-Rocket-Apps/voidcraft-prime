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
     * @param width how many blocks wide it is drawn
     * @param lift how many blocks above its own floor it stands: 1 when its block is part of the plating
     */
    record Place(double width, int lift) {
    }

    /**
     * @param grade its class, 0 to 4
     * @param hull what stands round it
     * @return how wide it is drawn, and on which layer: on the hull's skin when that gives it more room
     */
    static Place place(int grade, Hull hull) {
        double wanted = WIDTHS[Math.max(0, Math.min(WIDTHS.length - 1, grade))];
        double low = width(wanted, hull, 0);
        double high = low < wanted && !hull.at(0, 0, 1) ? width(wanted, hull, 1) : 0.0;
        return high > low ? new Place(high, 1) : new Place(low, 0);
    }

    private static double width(double wanted, Hull hull, int layer) {
        for (int ring = 1; ring <= 3; ring++) {
            // What its foot covers of the next ring of blocks round it.
            if (wanted <= 2.0 * ring - 1.0) {
                break;
            }
            if (!free(hull, ring, layer)) {
                return Math.min(wanted, 2.0 * ring - 1.0);
            }
        }
        return wanted;
    }

    /** Whether nothing stands in this ring of blocks, and half of it or more has hull under it. */
    private static boolean free(Hull hull, int ring, int layer) {
        int held = 0;
        for (int i = -ring; i <= ring; i++) {
            for (int j = -ring; j <= ring; j++) {
                if (Math.max(Math.abs(i), Math.abs(j)) != ring) {
                    continue;
                }
                if (hull.at(i, j, layer)) {
                    return false;
                }
                held += hull.at(i, j, layer - 1) ? 1 : 0;
            }
        }
        return held >= 4 * ring;
    }

    /**
     * @param x where its block faces
     * @param y where its block faces
     * @param z where its block faces
     * @param place how wide it is and on which layer it stands
     * @return from the emitter's own measure to its block's: it stands on the side its block is fixed by, or on the
     *     side it faces when that is the hull's skin
     */
    static Matrix4f stand(int x, int y, int z, Place place) {
        Quaternionf turn = y < 0 ? new Quaternionf().rotateX((float) Math.PI)
                : new Quaternionf().rotationTo(0.0f, 1.0f, 0.0f, x, y, z);
        float up = place.lift() - 0.5f;
        return new Matrix4f().translation(0.5f + up * x, 0.5f + up * y, 0.5f + up * z).rotate(turn)
                .scale((float) place.width());
    }

    /** @return which level of its model to draw, 0 the finest */
    static int level(double metres, double width) {
        double like = metres * 4.0 / Math.max(1.0, width);
        return like < WHOLE ? 0 : like < SECOND ? 1 : 2;
    }
}

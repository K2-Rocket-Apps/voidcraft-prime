package dev.voidcraft.adapter.fabric.client.tractor.look;

import org.joml.Matrix4f;
import org.joml.Quaternionf;

/**
 * Where and how large an emitter stands: as wide as its block, whatever its class and whatever stands round it. Pure.
 *
 * <p>It used to be 2 to 7 blocks wide by its class, and less where the hull round it left no room, so emitters of one
 * ship came in different sizes and the largest hid the hull.
 */
final class EmitterRoom {

    /** Blocks wide. */
    static final double WIDTH = 1.0;
    /** Metres within which it is drawn whole, and within which in its second level. */
    private static final double WHOLE = 12.0;
    private static final double SECOND = 40.0;

    private EmitterRoom() {
    }

    /**
     * @param x where its block faces
     * @param y where its block faces
     * @param z where its block faces
     * @return from the emitter's own measure to its block's: it stands on the side its block is fixed by
     */
    static Matrix4f stand(int x, int y, int z) {
        Quaternionf turn = y < 0 ? new Quaternionf().rotateX((float) Math.PI)
                : new Quaternionf().rotationTo(0.0f, 1.0f, 0.0f, x, y, z);
        return new Matrix4f().translation(0.5f - 0.5f * x, 0.5f - 0.5f * y, 0.5f - 0.5f * z).rotate(turn)
                .scale((float) WIDTH);
    }

    /** @return which level of its model to draw, 0 the finest */
    static int level(double metres) {
        return metres < WHOLE ? 0 : metres < SECOND ? 1 : 2;
    }
}

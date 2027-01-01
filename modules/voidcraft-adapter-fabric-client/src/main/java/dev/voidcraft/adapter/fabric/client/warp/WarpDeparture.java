package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.contract.warp.WarpRenderMotion;

/**
 * Where a crew member saw the ship spin up. The player can step off and still see her leave.
 * A ship id is meaningful only on the connection that supplied it.
 */
final class WarpDeparture {

    /** Retain the render transform for late sightings after spin-up, in client ticks. */
    static final int KEPT_TICKS = 60;

    private final Runnable forgetTransform;
    private WarpHull hull;
    private long ship = -1;
    private int unspun;

    WarpDeparture(Runnable forgetTransform) {
        this.forgetTransform = forgetTransform;
    }

    WarpHull hull() {
        return hull;
    }

    long ship() {
        return ship;
    }

    boolean mayRemember(long followed, long ridden) {
        return followed >= 0 && followed == ridden;
    }

    boolean mayStepOff(long followed, boolean stillAboard) {
        return hull != null && ship == followed && !stillAboard;
    }

    void engaging() {
        unspun = 0;
    }

    /** A sighting past the jump must not replace the departure point. */
    void see(long id, WarpHull now) {
        if (hull == null || ship != id
                || Math.abs(now.centre()[0] - hull.centre()[0]) + Math.abs(now.centre()[2] - hull.centre()[2])
                < WarpRenderMotion.JUMP_METRES) {
            hull = now;
            ship = id;
        }
    }

    void idle() {
        hull = null;
        if (unspun < KEPT_TICKS && ++unspun == KEPT_TICKS) {
            forgetTransform.run();
        }
    }

    void disconnected() {
        hull = null;
        ship = -1;
        unspun = 0;
        forgetTransform.run();
    }
}

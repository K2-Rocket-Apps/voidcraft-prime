package dev.voidcraft.client.warp;

import static dev.voidcraft.client.warp.ChaseRoad.less;
import static dev.voidcraft.client.warp.ChaseRoad.plus;

import dev.voidcraft.client.warp.WarpShots.Shot;

/** Leads the camera over as {@link ChaseCarry} does a ship when the chase it watches is laid anew; never over a cut. */
public final class ShotCarry {

    private Shot off;
    private int in;
    private long since;

    /**
     * @param was the shot of the chase as it was laid, now; null for none
     * @param is the shot of it as it is laid; null for none
     * @param cut which shot it is ({@link ChaseShots#cut})
     * @param now the clock, nanoseconds
     */
    public void changed(Shot was, Shot is, int cut, long now) {
        Shot drawn = led(was, cut, now);
        off = drawn == null || is == null ? null : new Shot(less(drawn.eye(), is.eye()), less(drawn.at(), is.at()),
                drawn.roll() - is.roll(), drawn.zoom() - is.zoom());
        in = cut;
        since = now;
    }

    /** @return the shot the camera has, when the chase has it at {@code is} */
    public Shot led(Shot is, int cut, long now) {
        double k = 1 - WarpMotion.ease(0, ChaseCarry.SECONDS, (now - since) / 1e9);
        if (cut != in || k <= 0) {
            off = null;
        }
        return is == null || off == null ? is : new Shot(plus(is.eye(), off.eye(), k), plus(is.at(), off.at(), k),
                is.roll() + off.roll() * k, is.zoom() + off.zoom() * k);
    }
}

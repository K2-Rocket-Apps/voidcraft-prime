package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.contract.warp.WarpRenderMotion;
import java.util.Optional;

/**
 * When a player out of her bubble in her spin-up has stepped off her (finding 5 of the 2026-12-28 live runs).
 *
 * <p>From the tick they leave her bubble her crew's picture is no longer theirs ({@link WarpHold#aboard} is empty), and
 * her hull is lit again only once they have stepped off and see her from outside. With a wait of
 * {@link #WAIT_TICKS} before every step-off, nothing lit her for those ticks: on film her hull went dark for about
 * 0.2 s in all three warps. The wait is for when the client does not yet know where her jump put her: then they are
 * parted from her by her jump, not by their own feet, and the record that says she has gone is a few ticks away. When
 * she still lies where she spun up, and they are near that place, they have walked, flown or dug off her: they step off
 * on the first tick out, and her outside picture starts on the same tick her crew's ends. (A jump that has moved her
 * or them further than {@link #JUMP_METRES} keeps them aboard by itself, {@code WarpHold.parted}.)
 *
 * <p>Only one clearly off her steps off on the first tick: more than {@link #EDGE_METRES} past her bubble. One at its
 * edge, a few hand-breadths out (hovering over her, or leaning off her rail), waits {@link #WAIT_TICKS} ticks out
 * without a break, as everyone did before, so that drifting in and out of her bubble does not flip them to the
 * outside view and back (review, 2026-12-28): the server takes whoever is in her bubble at the jump.
 */
final class WarpStepOff {

    /** How long a player may be out of her bubble before they are off her when the client cannot tell why, ticks. */
    static final int WAIT_TICKS = 5;
    /** How far past her bubble one must be to step off on the first tick out, metres. */
    static final double EDGE_METRES = 1.5;
    /** Further than any ship flies in a tick: a jump's distance. */
    static final double JUMP_METRES = WarpRenderMotion.JUMP_METRES;

    private WarpStepOff() {
    }

    /**
     * @param ticksOut how many ticks of her spin-up they have been out of her bubble, counting this one
     * @param pastBubble how far past her bubble they are, metres, unbounded when the client cannot tell
     * @param place where her middle was while she spun up with them aboard
     * @param herNow where her middle is now, empty when the client does not hold her
     * @param player where they are
     * @return whether they have stepped off her now
     */
    static boolean now(int ticksOut, double pastBubble, double[] place, Optional<double[]> herNow, double[] player) {
        if (ticksOut <= 0) {
            return false;
        }
        if (ticksOut >= WAIT_TICKS) {
            return true;
        }
        return pastBubble > EDGE_METRES && herNow.isPresent() && distance(herNow.get(), place) < JUMP_METRES
                && distance(player, place) < JUMP_METRES;
    }

    private static double distance(double[] a, double[] b) {
        double dx = a[0] - b[0];
        double dy = a[1] - b[1];
        double dz = a[2] - b[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}

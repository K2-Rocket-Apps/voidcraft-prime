package dev.voidcraft.application.automation;

import dev.voidcraft.model.ship.ShipKey;

/**
 * What PURSUE and ENGAGE ALL read to follow their target through warp (ADR-0187 D18): the target as the following
 * ship's own warp scanner last showed her crew, her own drive, and whether her crew have following switched on. It
 * gives nothing else of the target: no route, no destination, no order. The presses themselves go through the station
 * pipeline from the Helm server seat, as a crew's do.
 */
public interface WarpFollowing {

    /** A server with no warp: nothing is ever followed, and nothing is said about it. */
    WarpFollowing NONE = new WarpFollowing() {
        @Override
        public boolean available() {
            return false;
        }

        @Override
        public WarpPursuit.Sight sight(ShipKey ship, ShipKey target, long answeredSince) {
            return WarpPursuit.Sight.NONE;
        }

        @Override
        public boolean switchedOn(ShipKey ship, boolean pursuit) {
            return false;
        }
    };

    /** @return whether this server has warp at all */
    default boolean available() {
        return true;
    }

    /**
     * @param ship the following ship
     * @param target the ship followed
     * @param answeredSince the tick of the follow's last press: her drive's answer to an older order is not its answer
     * @return what her own scanner's latest picture shows of the target, and her own drive
     */
    WarpPursuit.Sight sight(ShipKey ship, ShipKey target, long answeredSince);

    /**
     * @param ship the following ship
     * @param pursuit true for a PURSUE &amp; DESTROY, false for ENGAGE ALL
     * @return whether her crew have following through warp switched on for it
     */
    boolean switchedOn(ShipKey ship, boolean pursuit);

    /**
     * Her follow's words changed: what it does now, or why it does not.
     *
     * @param ship the following ship
     * @param words the words, as the console says them
     */
    default void told(ShipKey ship, String words) {
    }
}

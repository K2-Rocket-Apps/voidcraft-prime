package dev.voidcraft.domain.station;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.LeaseEndReason;
import dev.voidcraft.model.time.TickStamp;

/**
 * Told when a control lease is granted or ends.
 *
 * <p>This is how a subsystem learns that someone is now flying, without the lease service knowing
 * what flying is. {@link HelmLeaseBridge} is the first implementation; shields, weapons, and
 * sensors attach the same way when their issues land.
 *
 * <p>Both callbacks run on the game thread inside the protocol call that caused them, so a
 * listener sees the lease change and the subsystem change in the same tick rather than one tick
 * later.
 */
public interface StationLeaseListener {

    /**
     * A lease was granted, whether by acquire, takeover, or transfer.
     *
     * @param lease the new lease
     * @param ship the live incarnation
     * @param tick the granting tick
     */
    default void onLeaseGranted(ControlLease lease, ShipHandle ship, TickStamp tick) {
    }

    /**
     * A lease stopped being held.
     *
     * @param lease the lease as it was
     * @param reason why it ended
     * @param ship the live incarnation
     * @param tick the ending tick
     */
    default void onLeaseEnded(
            ControlLease lease, LeaseEndReason reason, ShipHandle ship, TickStamp tick) {
    }
}

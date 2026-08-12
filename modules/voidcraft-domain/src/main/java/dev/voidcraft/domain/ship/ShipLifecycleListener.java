package dev.voidcraft.domain.ship;

import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;

/**
 * Notified when a ship moves through the lifecycle state machine.
 *
 * <p>Called in phases P0 and P8, the only two ADR-0002 lets lifecycle move in — the two phases that
 * can fence everything depending on it.
 *
 * <p>A listener runs <i>inside</i> the transition, so the ship is in neither state as far as the
 * rest of the tick is concerned. It must release what it holds for the old handle and must not
 * call back into the Ship API for the new one: that state is not settled until the transition
 * completes, which is why the transition value carries both handles rather than expecting a
 * listener to look either of them up.
 */
@FunctionalInterface
@CalledOn(ThreadRole.GAME)
@CalledIn({TickPhase.P0_RECONCILE_LIFECYCLE, TickPhase.P8_COMMIT})
public interface ShipLifecycleListener {

    /**
     * Handle one lifecycle transition.
     *
     * @param transition what moved, why, and when
     */
    void onLifecycleTransition(ShipLifecycleTransition transition);
}

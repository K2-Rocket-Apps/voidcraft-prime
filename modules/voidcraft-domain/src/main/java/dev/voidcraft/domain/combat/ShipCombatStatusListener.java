package dev.voidcraft.domain.combat;

import dev.voidcraft.model.combat.ShipCombatStatusChange;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;

/**
 * Told when a ship's combat status changes: the event the match runtime (#313) ends a match on.
 * Called on the game thread at the end of the tick the change was derived on; a listener must not
 * mutate the status system.
 */
@FunctionalInterface
@CalledOn(ThreadRole.GAME)
public interface ShipCombatStatusListener {

    /**
     * One ship's status changed.
     *
     * @param change before, after and when
     */
    void onCombatStatusChanged(ShipCombatStatusChange change);
}

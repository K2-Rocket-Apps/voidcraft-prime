package dev.voidcraft.domain.ship;

import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;

/**
 * Notified when a bounded region of a ship's blocks changes.
 *
 * <p>Called in phase P2 for a world-authored edit and in phase P8 for a Voidcraft commit, which are
 * the only two phases ADR-0002 lets structure move in. A listener that mutated authoritative state
 * from here would be writing structure inside a phase that has already frozen it for every solver
 * downstream, so listeners mark regions dirty and schedule bounded work; they do not solve.
 */
@FunctionalInterface
@CalledOn(ThreadRole.GAME)
@CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P8_COMMIT})
public interface ShipStructureListener {

    /**
     * Handle one structural change.
     *
     * @param change what changed, and where
     */
    void onStructureChanged(ShipStructureChange change);
}

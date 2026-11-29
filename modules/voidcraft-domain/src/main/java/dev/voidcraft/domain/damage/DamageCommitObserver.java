package dev.voidcraft.domain.damage;

import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;

/**
 * Notified after one damage plan's block, component, and shield mutations have all committed.
 *
 * <p>This exists because {@link LiveDamageHull} commits through
 * {@code commitWithoutStructureNotification}: a damage transaction that may still roll back a
 * component or a shield must not publish a structure event for blocks it is about to restore, so
 * the ordinary {@code ShipStructureListener} path is deliberately silent for damage and the
 * pipeline publishes a typed {@code TopologyInvalidation} instead. A consumer that needs to know
 * <em>which</em> cells a commit emptied — compartment topology, which mints a breach where a seal
 * used to be — needs the committed plan, not just the dirty region, and needs it only after the
 * whole transaction succeeded.
 *
 * <p>Observers run on the game thread, synchronously, in registration order, and only for plans
 * that actually committed. They must not mutate authoritative state here; they mark work dirty and
 * schedule it, exactly as a structure listener does.
 */
@FunctionalInterface
@CalledOn(ThreadRole.GAME)
@CalledIn(TickPhase.P8_COMMIT)
public interface DamageCommitObserver {

    /**
     * One plan committed.
     *
     * @param plan the committed plan, naming the ship, the mutations, and the dirtied cells
     * @param tick the tick the plan committed in
     */
    void onDamageCommitted(DamagePlan plan, TickStamp tick);

    /** Receives committed CONTACT changes. Provenance-aware observers can also read the original input. */
    default void onContactDamageCommitted(DamagePlan plan, TickStamp tick, ContactDamageRequest request) {
        onDamageCommitted(plan, tick);
    }
}

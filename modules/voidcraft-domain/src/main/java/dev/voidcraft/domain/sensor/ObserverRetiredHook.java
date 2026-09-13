package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.ObserverId;

/**
 * Something to drop when an observer stops existing.
 *
 * <p>Knowledge is not the only thing keyed by observer. A deep scan's subsystem mapping and a
 * Tactical officer's standing designation are too, and both are server-side stores that a player
 * controls the growth of by sitting down and standing up. Retiring an observer has to clear all of
 * them, and a hook is how the ones that live in other packages get told without the knowledge
 * ledger having to know they exist.
 */
@FunctionalInterface
public interface ObserverRetiredHook {

    /**
     * Drops whatever this hook holds for an observer that no longer exists.
     *
     * @param observer the retired observer
     */
    void retired(ObserverId observer);
}

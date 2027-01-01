package dev.voidcraft.domain.tractor;

/**
 * A subscriber to committed tractor group events (tractor v2): the broadcast to watching clients, and tests.
 * Kept apart from {@link TractorLinkHook} so the exhaustive switches over that hook's kinds stay as they are.
 *
 * <p>Called in P8, after the tick's link events, in commit order. A hook that throws is counted and skipped.
 */
@FunctionalInterface
public interface TractorGroupHook {

    /**
     * One committed group event.
     *
     * @param event the event
     */
    void onGroupEvent(TractorGroupEvent event);
}

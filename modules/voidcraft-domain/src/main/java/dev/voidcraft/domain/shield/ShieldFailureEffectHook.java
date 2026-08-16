package dev.voidcraft.domain.shield;

/**
 * Receives committed shield failure consequences.
 *
 * <p>The fires, sparks, and audio issues subscribe here. The hook runs on the game thread in P8
 * after the consequence committed; implementations must be cheap and must not mutate shield or
 * component state re-entrantly.
 */
public interface ShieldFailureEffectHook {

    /**
     * One committed failure consequence.
     *
     * @param event what happened
     */
    void onShieldFailure(ShieldFailureEvent event);

    /**
     * One committed Issue #22 frequency-warfare impact. Default no-op so existing Issue #21
     * implementations need not change.
     *
     * @param event what happened
     */
    default void onShieldImpact(ShieldImpactEvent event) {
    }
}

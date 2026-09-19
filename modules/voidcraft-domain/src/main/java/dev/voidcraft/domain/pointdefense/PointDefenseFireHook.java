package dev.voidcraft.domain.pointdefense;

/**
 * Receives every committed point-defense engagement of one ship in one tick, hit or miss.
 *
 * <p>The presentation of point-defense <i>fire</i> subscribes here. It is the counterpart of
 * {@code WeaponFireEffectHook} and is separate from {@code ProjectileEffectHook} for the reason that
 * one is: an intercept is something that happened to a round, and is already announced through
 * {@code ProjectileEffectHook#onIntercept}, whereas firing happens whether or not anything is
 * stopped. A miss is fired all the same, and until this hook existed it was invisible.
 *
 * <p>The hook runs on the game thread in P7, after every mount on the ship has engaged; implementations
 * must be cheap and must not mutate point-defense, projectile, power, or component state re-entrantly.
 */
public interface PointDefenseFireHook {

    /**
     * One ship's engagements for one tick. Never called for a tick in which nothing was fired.
     *
     * @param event what happened
     */
    void onVolley(PointDefenseVolleyEvent event);
}

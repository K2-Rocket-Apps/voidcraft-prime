package dev.voidcraft.domain.weapon;

/**
 * Receives every committed Issue #25 fire attempt, hit or miss.
 *
 * <p>The beam tracer and discharge audio subscribe here. The hook runs on the game thread in P7,
 * immediately after {@link WeaponSystem#resolveFire}'s raycast; implementations must be cheap and
 * must not mutate weapon, power, or damage state re-entrantly.
 */
public interface WeaponFireEffectHook {

    /**
     * One resolved fire attempt.
     *
     * @param event what happened
     */
    void onWeaponFire(WeaponFireEvent event);
}

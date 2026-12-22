package dev.voidcraft.domain.drone;

import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Server-side evidence that a ship is under fire (spec section 13): a shield impact or a committed hull hit within
 * {@link DroneThreatPort#UNDER_FIRE_TICKS}. O(1) per question; one map entry per ship ever hit, removed by
 * {@link #forget} when the ship retires.
 */
public final class RecentHostility implements DroneThreatPort, DamageCommitObserver {

    private final Function<ShipKey, Optional<TickStamp>> lastShieldImpact;
    private final Map<ShipKey, Long> lastHullHit = new HashMap<>();

    /**
     * @param lastShieldImpact the tick of a ship's latest shield impact, from the shield system
     */
    public RecentHostility(Function<ShipKey, Optional<TickStamp>> lastShieldImpact) {
        this.lastShieldImpact = Objects.requireNonNull(lastShieldImpact, "lastShieldImpact");
    }

    @Override
    public void onDamageCommitted(DamagePlan plan, TickStamp tick) {
        // Neither a collision nor the heat of a star is anybody shooting at her.
        if (plan.kind() == DamageKind.CONTACT || plan.kind() == DamageKind.ENVIRONMENT) {
            return;
        }
        lastHullHit.merge(plan.ship().ship(), tick.tick(), Math::max);
    }

    @Override
    public boolean hostileEvidence(ShipKey ship, TickStamp now) {
        long since = now.tick() - UNDER_FIRE_TICKS;
        Long hull = lastHullHit.get(ship);
        if (hull != null && hull >= since) {
            return true;
        }
        return lastShieldImpact.apply(ship).filter(tick -> tick.tick() >= since).isPresent();
    }

    /** Drops a retired ship. */
    public void forget(ShipKey ship) {
        lastHullHit.remove(ship);
    }
}

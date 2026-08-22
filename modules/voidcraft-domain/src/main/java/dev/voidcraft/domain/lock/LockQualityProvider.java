package dev.voidcraft.domain.lock;

import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;

/**
 * The authoritative lock/guidance-quality input contract. Guidance consumes this, never raw
 * target state, so a later real sensor/EWAR implementation (Issue #34) drops in without an API
 * change, and a test can inject a scripted implementation for deterministic scenarios.
 */
public interface LockQualityProvider {

    /**
     * @param observer the ship whose launcher/projectile is asking
     * @param target the designated target
     * @param tick the asking tick
     * @return this tick's authoritative quality view for that target
     */
    LockQualityView query(ShipHandle observer, TargetRef target, TickStamp tick);
}

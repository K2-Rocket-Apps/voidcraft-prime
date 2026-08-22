package dev.voidcraft.domain.lock;

import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * Production lock quality: a bounded range-based falloff between two observed ships' kinematics.
 * This is deliberately not omniscient — quality reaches zero at {@code maxRangeMetres} — but it is
 * also deliberately not real sensors: no line-of-sight, occlusion, or EWAR term exists yet. Issue
 * #34 replaces or wraps this; nothing here assumes it is the final word.
 */
public final class DefaultLockQualityProvider implements LockQualityProvider {

    private final ShipStatePort shipState;
    private final ShipDirectory ships;
    private final int maxRangeMetres;

    /**
     * @param shipState the physics view the observer's and the target's kinematics are read from
     * @param ships the directory a bare target key's live handle is resolved through
     * @param maxRangeMetres the range beyond which lock quality is zero; positive
     */
    public DefaultLockQualityProvider(ShipStatePort shipState, ShipDirectory ships, int maxRangeMetres) {
        this.shipState = Objects.requireNonNull(shipState, "shipState");
        this.ships = Objects.requireNonNull(ships, "ships");
        if (maxRangeMetres <= 0) {
            throw new IllegalArgumentException("maxRangeMetres must be positive");
        }
        this.maxRangeMetres = maxRangeMetres;
    }

    @Override
    public LockQualityView query(ShipHandle observer, TargetRef target, TickStamp tick) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(tick, "tick");
        ShipResult<ShipHandle> targetHandle = resolveLiveHandle(target);
        if (!targetHandle.isAvailable()) {
            return new LockQualityView(target, LockQuality.NONE, tick);
        }
        ShipResult<ShipKinematics> observerView = shipState.kinematicsOf(observer);
        ShipResult<ShipKinematics> targetView = shipState.kinematicsOf(targetHandle.orElseThrow());
        if (!observerView.isAvailable() || !targetView.isAvailable()) {
            return new LockQualityView(target, LockQuality.NONE, tick);
        }
        WorldPoint observerPosition = observerView.orElseThrow().frame().worldAnchor();
        WorldPoint targetPosition = targetView.orElseThrow().frame().worldAnchor();
        double distance = observerPosition.distanceTo(targetPosition);
        if (distance >= maxRangeMetres) {
            return new LockQualityView(target, LockQuality.NONE, tick);
        }
        int quality = (int) Math.round(1000.0 * (1.0 - distance / maxRangeMetres));
        return new LockQualityView(target, new LockQuality(Math.max(0, Math.min(1000, quality))), tick);
    }

    /**
     * Resolves the target's current live handle instead of fabricating one.
     *
     * <p>A {@link TargetRef} names a stable {@link dev.voidcraft.model.ship.ShipKey}, not an
     * incarnation. Fabricating {@link dev.voidcraft.model.ship.ShipEpoch#INITIAL} for the returned
     * handle would make {@code shipState.kinematicsOf} spuriously refuse with an epoch-mismatch
     * fault for almost every live target after its first lifecycle transition — ships accumulate
     * epoch bumps over their lifetime, per {@code ShipEpoch}'s own Javadoc. {@link
     * ShipDirectory#resolve} is the port that turns the stable key into today's handle, and its own
     * contract already reports {@code SHIP_UNKNOWN} or the ship's lifecycle state's own refusal when
     * the ship exists but is not addressable — exactly the case where a target cannot legitimately be
     * locked onto. That refusal is treated identically to an unavailable {@code kinematicsOf} result
     * by the caller above.
     *
     * @param target the designated target
     * @return the target's live handle, or the directory's fault when it has none
     */
    private ShipResult<ShipHandle> resolveLiveHandle(TargetRef target) {
        return ships.resolve(target.ship());
    }
}

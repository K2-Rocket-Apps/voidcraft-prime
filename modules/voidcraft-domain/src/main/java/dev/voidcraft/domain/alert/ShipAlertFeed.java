package dev.voidcraft.domain.alert;

import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.domain.lock.LockChangeEvent;
import dev.voidcraft.domain.lock.LockEventHook;
import dev.voidcraft.domain.pointdefense.PointDefenseFireHook;
import dev.voidcraft.domain.pointdefense.PointDefenseVolleyEvent;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileLaunchEvent;
import dev.voidcraft.domain.shield.ShieldFailureEffectHook;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Turns the domain's committed event hooks into Issue #161 alert occurrences.
 *
 * <p>Every method here is called by a system after it has committed the outcome it reports — a
 * shield impact inside the damage transaction's publish, a damage plan in P8, a volley once fired,
 * a lock transition once decided, a launch once the munition exists — so an alert is never raised
 * for something that did not happen. The composition root subscribes one instance beside each
 * hook's existing consumer; nothing here decides presentation.
 *
 * <p>What each event is allowed to name is fixed by the vocabulary: a launch names no shooter, a
 * lock loss names no target, and a hit names only this ship's own region or cell.
 */
@CalledOn(ThreadRole.GAME)
public final class ShipAlertFeed
        implements ShieldFailureEffectHook, DamageCommitObserver, PointDefenseFireHook, LockEventHook,
                ProjectileEffectHook {

    private final ShipAlertSystem alerts;
    private final Function<ProjectileKey, Optional<ShipKey>> targetOfProjectile;
    private final Function<ObserverId, Optional<ShipKey>> shipOfObserver;

    /**
     * @param alerts the alert system occurrences are recorded in
     * @param targetOfProjectile the committed target of a live projectile, if it was fired at a hull
     * @param shipOfObserver the ship a sensor observer seat belongs to
     */
    public ShipAlertFeed(
            ShipAlertSystem alerts,
            Function<ProjectileKey, Optional<ShipKey>> targetOfProjectile,
            Function<ObserverId, Optional<ShipKey>> shipOfObserver) {
        this.alerts = Objects.requireNonNull(alerts, "alerts");
        this.targetOfProjectile = Objects.requireNonNull(targetOfProjectile, "targetOfProjectile");
        this.shipOfObserver = Objects.requireNonNull(shipOfObserver, "shipOfObserver");
    }

    @Override
    public void onShieldImpact(ShieldImpactEvent event) {
        Objects.requireNonNull(event, "event");
        // A fully bypassed hit is not told to anyone: its mere existence says "that frequency
        // matched", the oracle ShieldImpactBroadcastHook refuses for the same reason. The hull
        // damage it does is still reported, as a breach.
        if (event.severity() != ShieldImpactSeverity.NONE) {
            alerts.raise(event.ship(), ShipAlertKind.SHIELDS_HIT,
                    Optional.of(ShipAlertSubject.region(event.region())), AlertLevel.CAUTION, event.tick());
        }
        if (event.collapsed()) {
            alerts.raise(event.ship(), ShipAlertKind.SHIELDS_COLLAPSED,
                    Optional.of(ShipAlertSubject.region(event.region())), AlertLevel.CRITICAL, event.tick());
        }
    }

    @Override
    public void onShieldFailure(ShieldFailureEvent event) {
        Objects.requireNonNull(event, "event");
        if (event.kind() == ShieldFailureEvent.Kind.COLLAPSE) {
            alerts.raise(event.ship(), ShipAlertKind.SHIELDS_COLLAPSED,
                    Optional.of(ShipAlertSubject.region(event.region())), AlertLevel.CRITICAL, event.tick());
        }
    }

    @Override
    public void onDamageCommitted(DamagePlan plan, TickStamp tick) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(tick, "tick");
        // A breach is a committed plan that removed hull. A plan that only weakened blocks or
        // struck components is not one: those raise nothing here and surface through the
        // conditions they cause, if any.
        for (BlockMutation mutation : plan.mutations()) {
            if (mutation instanceof BlockMutation.RemoveBlock removed) {
                alerts.raise(plan.ship().ship(), ShipAlertKind.HULL_BREACH,
                        Optional.of(ShipAlertSubject.cell(removed.cell())), AlertLevel.CRITICAL, tick);
                return;
            }
        }
    }

    @Override
    public void onVolley(PointDefenseVolleyEvent event) {
        Objects.requireNonNull(event, "event");
        if (!event.shots().isEmpty()) {
            alerts.raise(event.ship(), ShipAlertKind.POINT_DEFENSE_ENGAGING, Optional.empty(),
                    AlertLevel.CAUTION, event.tick());
        }
    }

    @Override
    public void onLockChanged(LockChangeEvent event) {
        Objects.requireNonNull(event, "event");
        boolean wasHeld = event.from() == LockState.LOCKED || event.from() == LockState.DEGRADED;
        if (!wasHeld || event.to() != LockState.BROKEN) {
            return;
        }
        // Raised on the ship holding the lock, naming nothing: which target was lost is exactly
        // the kind of fact ADR-0031 keeps behind a per-observer contact token, and an alert that
        // reached a crew member whose seat never held that token must not carry it.
        shipOfObserver.apply(event.observer()).ifPresent(ship ->
                alerts.raise(ship, ShipAlertKind.TARGET_LOCK_LOST, Optional.empty(), AlertLevel.WARNING,
                        event.at()));
    }

    @Override
    public void onLaunch(ProjectileLaunchEvent event) {
        Objects.requireNonNull(event, "event");
        // Raised on the target, never the shooter, and naming neither: the defending crew learns
        // that something is inbound, which its own sensors would, and not who fired it.
        targetOfProjectile.apply(event.key()).ifPresent(target ->
                alerts.raise(target, ShipAlertKind.TORPEDO_INCOMING, Optional.empty(), AlertLevel.CRITICAL,
                        event.tick()));
    }
}

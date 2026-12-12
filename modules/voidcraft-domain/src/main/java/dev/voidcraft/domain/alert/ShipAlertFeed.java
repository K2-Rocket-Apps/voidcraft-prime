package dev.voidcraft.domain.alert;

import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.domain.lock.LockChangeEvent;
import dev.voidcraft.domain.lock.LockEventHook;
import dev.voidcraft.domain.pointdefense.PointDefenseFireHook;
import dev.voidcraft.domain.pointdefense.PointDefenseVolleyEvent;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileLaunchEvent;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.shield.ShieldFailureEffectHook;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectileState;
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
                ProjectileEffectHook, TractorLinkHook {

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
        if (event.severity() == ShieldImpactSeverity.NONE) {
            return;
        }
        alerts.raise(event.ship(), ShipAlertKind.SHIELDS_HIT,
                Optional.of(ShipAlertSubject.region(event.region())), AlertLevel.CAUTION, event.tick());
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
        if (plan.kind() == DamageKind.CONTACT) {
            crushed(plan, tick);
            return;
        }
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

    /**
     * Issue #685 (E3): a crash's committed slice is "hull crushed", not a breach. WARNING when it took a block away,
     * CAUTION when it only dented the hull; nothing when it changed no cell (a slice of component shock alone).
     */
    private void crushed(DamagePlan plan, TickStamp tick) {
        for (BlockMutation mutation : plan.mutations()) {
            if (mutation instanceof BlockMutation.RemoveBlock removed) {
                alerts.raise(plan.ship().ship(), ShipAlertKind.HULL_CRUSHED,
                        Optional.of(ShipAlertSubject.cell(removed.cell())), AlertLevel.WARNING, tick);
                return;
            }
        }
        if (!plan.integrityChanges().isEmpty()) {
            alerts.raise(plan.ship().ship(), ShipAlertKind.HULL_CRUSHED,
                    Optional.of(ShipAlertSubject.cell(plan.integrityChanges().get(0).cell())), AlertLevel.CAUTION,
                    tick);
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
    public void onTractorEvent(TractorLinkHook.Event event) {
        Objects.requireNonNull(event, "event");
        // ADR-0072 D10: only a link that ended on a fault is a loss. A crew's own release and a push
        // that carried its target clear are the two ways a beam is meant to end, and an alarm for what
        // the crew just chose to do is one they learn to ignore. Raised on the source, naming only its
        // own emitter — never the ship it held, which is a sensor fact the alert may not carry.
        if (event.kind() != TractorLinkHook.Kind.ENDED || !event.code().orElseThrow().isFault()) {
            return;
        }
        alerts.raise(event.source(), ShipAlertKind.TRACTOR_LOST,
                Optional.of(ShipAlertSubject.component(event.emitter())), AlertLevel.WARNING, event.tick());
    }

    @Override
    public void onLaunch(ProjectileLaunchEvent event) {
        Objects.requireNonNull(event, "event");
        // Raised on the target, never the shooter, and naming neither: the defending crew learns
        // that something is inbound, not who fired it. Whether the crew may learn even that is the
        // lookup's decision — see detectedTargets, which asks the crew's own sensor knowledge.
        targetOfProjectile.apply(event.key()).ifPresent(target ->
                alerts.raise(target, ShipAlertKind.TORPEDO_INCOMING, Optional.empty(), AlertLevel.CRITICAL,
                        event.tick()));
    }

    /**
     * The production {@code targetOfProjectile}: a launch's committed target, but only when that
     * target's own crew holds a contact on the ship that fired it.
     *
     * <p>A launch alert is a sensor answer, and ADR-0031 says a crew knows only what its own sensors
     * have earned. Without this, a hull nobody aboard the target had detected could fire from beyond
     * sensor range and the target would still be told, the tick of launch, that it was the target and
     * how many rounds were coming — which an independent review of the first draft caught. The
     * question is the same one {@code ContactProjector} asks before disclosing a contact at all: does
     * any seat aboard the target hold a projectable contact on the shooter.
     *
     * @param projectiles the committed state of a live projectile
     * @param knowledge every seat's sensor knowledge
     * @return the lookup the feed is constructed with
     */
    public static Function<ProjectileKey, Optional<ShipKey>> detectedTargets(
            Function<ProjectileKey, Optional<ProjectileState>> projectiles, KnowledgeLedger knowledge) {
        Objects.requireNonNull(projectiles, "projectiles");
        Objects.requireNonNull(knowledge, "knowledge");
        return key -> projectiles.apply(key).flatMap(state -> state.target()
                .map(TargetRef::ship)
                .filter(target -> crewHoldsContact(knowledge, target, state.ownerShip())));
    }

    private static boolean crewHoldsContact(KnowledgeLedger knowledge, ShipKey crewShip, ShipKey contact) {
        for (ObserverKnowledge seat : knowledge.all()) {
            if (seat.context().ship().equals(crewShip)
                    && seat.of(contact).filter(record -> record.state().projectable()).isPresent()) {
                return true;
            }
        }
        return false;
    }
}

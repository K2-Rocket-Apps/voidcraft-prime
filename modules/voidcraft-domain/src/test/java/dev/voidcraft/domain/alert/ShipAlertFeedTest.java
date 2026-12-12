package dev.voidcraft.domain.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.lock.LockChangeEvent;
import dev.voidcraft.domain.pointdefense.PointDefenseVolleyEvent;
import dev.voidcraft.domain.projectile.ProjectileLaunchEvent;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.model.alert.ShipAlert;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.alert.ShipAlertView;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.pointdefense.InterceptOutcome;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #161's event half: each committed domain hook the feed is subscribed to raises exactly the
 * alert the vocabulary says it should, on the ship it is about, naming only what that ship may be
 * told.
 *
 * <p>Every event here is a real record built through its real constructor, and every assertion
 * reads the {@link ShipAlertSystem}'s own view of the ship, so a test that passes is observing what
 * a crew would be shown rather than which method was called.
 */
class ShipAlertFeedTest {

    private static final ShipKey OWN = new ShipKey(11L);
    private static final ShipKey OTHER = new ShipKey(22L);
    private static final ObserverId OWN_SEAT = new ObserverId(5L);
    private static final ObserverId STRANGER_SEAT = new ObserverId(6L);
    private static final ProjectileKey AIMED = new ProjectileKey(301L);
    private static final ProjectileKey UNGUIDED = new ProjectileKey(302L);
    private static final TickStamp TICK = new TickStamp(40L);

    private final ShipAlertSystem alerts = new ShipAlertSystem();
    private final ShipAlertFeed feed = new ShipAlertFeed(
            alerts,
            key -> key.equals(AIMED) ? Optional.of(OWN) : Optional.empty(),
            observer -> Optional.ofNullable(Map.of(OWN_SEAT, OTHER).get(observer)));

    @Test
    @DisplayName("a shield impact that registered raises SHIELDS_HIT naming the region it struck")
    void aShieldImpactRaisesShieldsHit() {
        feed.onShieldImpact(impact(ShieldRegion.PORT, ShieldImpactSeverity.HEAVY, false));

        ShipAlertView view = alerts.view(OWN, TICK);
        assertEquals(1, view.alerts().size(), "one impact is one alert: " + view);
        ShipAlert hit = only(view, ShipAlertKind.SHIELDS_HIT);
        assertEquals(Optional.of(ShipAlertSubject.region(ShieldRegion.PORT)), hit.subject());
        assertEquals(AlertLevel.CAUTION, hit.level());
        assertEquals(1, hit.count());
    }

    @Test
    @DisplayName("a fully bypassed impact raises nothing, so an alert cannot confirm a frequency match")
    void aBypassedImpactRaisesNothing() {
        feed.onShieldImpact(impact(ShieldRegion.FORWARD, ShieldImpactSeverity.NONE, false));

        assertEquals(ShipAlertView.nominal(), alerts.view(OWN, TICK));
        assertEquals(0, alerts.raisedOccurrences());
    }

    @Test
    @DisplayName("an impact that collapsed its region also raises SHIELDS_COLLAPSED on that region")
    void aCollapsingImpactAlsoRaisesCollapse() {
        feed.onShieldImpact(impact(ShieldRegion.DORSAL, ShieldImpactSeverity.COLLAPSE, true));

        ShipAlertView view = alerts.view(OWN, TICK);
        // ADR-0068: an event is a row, not the ship condition; the held collapse sets that.
        assertEquals(AlertLevel.NOMINAL, view.shipLevel());
        ShipAlert collapsed = only(view, ShipAlertKind.SHIELDS_COLLAPSED);
        assertEquals(Optional.of(ShipAlertSubject.region(ShieldRegion.DORSAL)), collapsed.subject());
        assertEquals(AlertLevel.CRITICAL, collapsed.level());
        assertEquals(Optional.of(ShipAlertSubject.region(ShieldRegion.DORSAL)),
                only(view, ShipAlertKind.SHIELDS_HIT).subject());
        assertEquals(ShipAlertKind.SHIELDS_COLLAPSED, view.alerts().get(0).kind(), "collapse ranks first");
    }

    @Test
    @DisplayName("a shield COLLAPSE failure raises SHIELDS_COLLAPSED; a TRIP raises nothing")
    void onlyACollapseFailureRaises() {
        feed.onShieldFailure(failure(ShieldRegion.AFT, ShieldFailureEvent.Kind.TRIP));
        assertEquals(ShipAlertView.nominal(), alerts.view(OWN, TICK));

        feed.onShieldFailure(failure(ShieldRegion.AFT, ShieldFailureEvent.Kind.COLLAPSE));
        ShipAlertView view = alerts.view(OWN, TICK);
        assertEquals(1, view.alerts().size());
        ShipAlert collapsed = only(view, ShipAlertKind.SHIELDS_COLLAPSED);
        assertEquals(Optional.of(ShipAlertSubject.region(ShieldRegion.AFT)), collapsed.subject());
        assertEquals(AlertLevel.CRITICAL, collapsed.level());
    }

    @Test
    @DisplayName("a committed plan that removed hull raises a CRITICAL HULL_BREACH naming the removed cell")
    void aRemovalRaisesHullBreach() {
        BlockCell breached = new BlockCell(3, -2, 7);
        feed.onDamageCommitted(plan(List.of(
                new BlockMutation.SetBlock(new BlockCell(3, -1, 7), new BlockTypeId("voidcraft", "scorched_hull")),
                new BlockMutation.RemoveBlock(breached))), TICK);

        ShipAlertView view = alerts.view(OWN, TICK);
        assertEquals(1, view.alerts().size());
        ShipAlert breach = only(view, ShipAlertKind.HULL_BREACH);
        assertEquals(AlertLevel.CRITICAL, breach.level());
        assertEquals(Optional.of(ShipAlertSubject.cell(breached)), breach.subject());
        assertEquals(ShipAlertView.nominal(), alerts.view(OTHER, TICK), "only the plan's own ship is told");
    }

    @Test
    @DisplayName("a crash that crushed a block away raises HULL_CRUSHED at WARNING, not a breach")
    void aCrashThatRemovedHullIsCrushedNotBreached() {
        BlockCell crushed = new BlockCell(2, 0, 9);
        feed.onDamageCommitted(contact(List.of(new BlockMutation.RemoveBlock(crushed)), List.of()), TICK);

        ShipAlertView view = alerts.view(OWN, TICK);
        assertEquals(1, view.alerts().size());
        ShipAlert alert = only(view, ShipAlertKind.HULL_CRUSHED);
        assertEquals(AlertLevel.WARNING, alert.level());
        assertEquals(Optional.of(ShipAlertSubject.cell(crushed)), alert.subject());
        assertEquals(ShipAlertView.nominal(), alerts.view(OTHER, TICK), "only the plan's own ship is told");
    }

    @Test
    @DisplayName("a crash that only dented the hull raises HULL_CRUSHED at CAUTION naming the dented cell")
    void aCrashThatOnlyDentedIsACaution() {
        BlockCell dented = new BlockCell(-1, 0, 4);
        feed.onDamageCommitted(contact(List.of(), List.of(new BlockIntegrityChange(dented,
                new BlockTypeId("voidcraft", "hull_plate"), 10, 10, 6))), TICK);

        ShipAlert alert = only(alerts.view(OWN, TICK), ShipAlertKind.HULL_CRUSHED);
        assertEquals(AlertLevel.CAUTION, alert.level());
        assertEquals(Optional.of(ShipAlertSubject.cell(dented)), alert.subject());
    }

    @Test
    @DisplayName("a crash slice that changed no cell (component shock alone) raises nothing")
    void aCrashSliceThatChangedNoCellRaisesNothing() {
        feed.onDamageCommitted(contact(List.of(), List.of()), TICK);

        assertEquals(ShipAlertView.nominal(), alerts.view(OWN, TICK));
    }

    @Test
    @DisplayName("a committed plan that only replaced blocks is not a breach and raises nothing")
    void onlySetBlocksRaiseNothing() {
        feed.onDamageCommitted(plan(List.of(
                new BlockMutation.SetBlock(new BlockCell(0, 0, 0), new BlockTypeId("voidcraft", "scorched_hull")))),
                TICK);

        assertEquals(ShipAlertView.nominal(), alerts.view(OWN, TICK));
        assertEquals(0, alerts.trackedShips());
    }

    @Test
    @DisplayName("a point-defense volley raises POINT_DEFENSE_ENGAGING on the ship that fired it")
    void aVolleyRaisesEngaging() {
        PointDefenseVolleyEvent.Shot shot = new PointDefenseVolleyEvent.Shot(
                new ModelPoint(1.5, 0.5, 0.5), new ModelPoint(2.0, 0.0, 10.0), InterceptOutcome.HIT);
        feed.onVolley(new PointDefenseVolleyEvent(OWN, List.of(shot, shot), TICK));

        ShipAlert engaging = only(alerts.view(OWN, TICK), ShipAlertKind.POINT_DEFENSE_ENGAGING);
        assertEquals(Optional.empty(), engaging.subject());
        assertEquals(AlertLevel.CAUTION, engaging.level());
    }

    @Test
    @DisplayName("a held lock that breaks raises TARGET_LOCK_LOST on the observer's ship, naming no target")
    void aBrokenHeldLockRaisesLockLost() {
        feed.onLockChanged(lock(OWN_SEAT, LockState.LOCKED, LockState.BROKEN));

        ShipAlertView view = alerts.view(OTHER, TICK);
        ShipAlert lost = only(view, ShipAlertKind.TARGET_LOCK_LOST);
        assertEquals(Optional.empty(), lost.subject(), "a lock loss never names the target");
        assertEquals(AlertLevel.WARNING, lost.level());
        assertEquals(ShipAlertView.nominal(), alerts.view(OWN, TICK), "the lock's target is not told");
    }

    @Test
    @DisplayName("a DEGRADED lock that breaks also counts as a held lock lost")
    void aBrokenDegradedLockRaisesLockLost() {
        feed.onLockChanged(lock(OWN_SEAT, LockState.DEGRADED, LockState.BROKEN));

        assertEquals(Optional.empty(), only(alerts.view(OTHER, TICK), ShipAlertKind.TARGET_LOCK_LOST).subject());
    }

    @Test
    @DisplayName("an acquisition that fails, a crew release, and an unknown observer raise nothing")
    void otherLockChangesRaiseNothing() {
        feed.onLockChanged(lock(OWN_SEAT, LockState.ACQUIRING, LockState.BROKEN));
        feed.onLockChanged(lock(OWN_SEAT, LockState.LOCKED, LockState.RELEASED));
        feed.onLockChanged(lock(STRANGER_SEAT, LockState.LOCKED, LockState.BROKEN));

        assertEquals(ShipAlertView.nominal(), alerts.view(OTHER, TICK));
        assertEquals(ShipAlertView.nominal(), alerts.view(OWN, TICK));
        assertEquals(0, alerts.raisedOccurrences());
        assertEquals(0, alerts.trackedShips());
    }

    @Test
    @DisplayName("a launch aimed at a hull raises TORPEDO_INCOMING on the target, naming no one")
    void aLaunchRaisesTorpedoIncomingOnTheTarget() {
        feed.onLaunch(launch(AIMED));

        ShipAlert incoming = only(alerts.view(OWN, TICK), ShipAlertKind.TORPEDO_INCOMING);
        assertEquals(Optional.empty(), incoming.subject(), "a launch never names its shooter");
        assertEquals(AlertLevel.CRITICAL, incoming.level());
        assertEquals(1, alerts.trackedShips(), "the shooter, whoever it was, holds no book");
        assertEquals(ShipAlertView.nominal(), alerts.view(OTHER, TICK));
    }

    @Test
    @DisplayName("a tractor beam that breaks on a fault raises TRACTOR_LOST on its source, naming only its emitter")
    void aFaultedTractorEndRaisesTractorLost() {
        dev.voidcraft.model.component.ComponentKey emitter = new dev.voidcraft.model.component.ComponentKey(77L);
        feed.onTractorEvent(tractorEnd(emitter, dev.voidcraft.model.tractor.TractorFaultCode.OVERSTRAINED));

        ShipAlert lost = only(alerts.view(OWN, TICK), ShipAlertKind.TRACTOR_LOST);
        assertEquals(Optional.of(dev.voidcraft.model.alert.ShipAlertSubject.component(emitter)), lost.subject());
        assertEquals(AlertLevel.WARNING, lost.level());
        assertEquals(ShipAlertView.nominal(), alerts.view(OTHER, TICK), "the ship it held is not told this way");
    }

    @Test
    @DisplayName("a crew release, a completed push, a latch and a refused engage raise no TRACTOR_LOST")
    void deliberateEndsAndOtherTransitionsRaiseNothing() {
        dev.voidcraft.model.component.ComponentKey emitter = new dev.voidcraft.model.component.ComponentKey(77L);
        feed.onTractorEvent(tractorEnd(emitter, dev.voidcraft.model.tractor.TractorFaultCode.RELEASED_BY_CREW));
        feed.onTractorEvent(tractorEnd(emitter, dev.voidcraft.model.tractor.TractorFaultCode.PUSHED_CLEAR));
        feed.onTractorEvent(new dev.voidcraft.domain.tractor.TractorLinkHook.Event(
                dev.voidcraft.domain.tractor.TractorLinkHook.Kind.LATCHED, 3L, OWN, emitter, Optional.of(OTHER),
                dev.voidcraft.model.tractor.TractorMode.HOLD, Optional.empty(), 0, TICK));
        feed.onTractorEvent(new dev.voidcraft.domain.tractor.TractorLinkHook.Event(
                dev.voidcraft.domain.tractor.TractorLinkHook.Kind.REFUSED, 0L, OWN, emitter, Optional.empty(),
                dev.voidcraft.model.tractor.TractorMode.HOLD,
                Optional.of(dev.voidcraft.model.tractor.TractorFaultCode.NO_HULL_ON_LINE), 0, TICK));

        assertEquals(0, alerts.raisedOccurrences());
        assertEquals(ShipAlertView.nominal(), alerts.view(OWN, TICK));
    }

    private static dev.voidcraft.domain.tractor.TractorLinkHook.Event tractorEnd(
            dev.voidcraft.model.component.ComponentKey emitter, dev.voidcraft.model.tractor.TractorFaultCode code) {
        return new dev.voidcraft.domain.tractor.TractorLinkHook.Event(
                dev.voidcraft.domain.tractor.TractorLinkHook.Kind.ENDED, 3L, OWN, emitter, Optional.of(OTHER),
                dev.voidcraft.model.tractor.TractorMode.PULL, Optional.of(code), 400, TICK);
    }

    @Test
    @DisplayName("a launch with no committed hull target raises nothing")
    void anUntargetedLaunchRaisesNothing() {
        feed.onLaunch(launch(UNGUIDED));

        assertEquals(0, alerts.raisedOccurrences());
        assertEquals(0, alerts.trackedShips());
    }

    private static ShipAlert only(ShipAlertView view, ShipAlertKind kind) {
        List<ShipAlert> matching = view.alerts().stream().filter(alert -> alert.kind() == kind).toList();
        assertEquals(1, matching.size(), "expected exactly one " + kind + " in " + view);
        assertTrue(matching.get(0).count() >= 1);
        return matching.get(0);
    }

    private static ShieldImpactEvent impact(ShieldRegion region, ShieldImpactSeverity severity, boolean collapsed) {
        ModelVector outward = region.outwardAxis();
        ModelVector tangentU = outward.x() != 0 ? new ModelVector(0, 0, 1) : new ModelVector(1, 0, 0);
        ModelVector tangentV = outward.y() != 0 ? new ModelVector(0, 0, 1) : new ModelVector(0, 1, 0);
        ShieldSurfaceAnchor anchor = new ShieldSurfaceAnchor(
                region, ModelPoint.ORIGIN, outward, tangentU, tangentV, 4.0, 4.0, 1.5);
        int bypass = severity == ShieldImpactSeverity.NONE ? 1000 : 0;
        return new ShieldImpactEvent(
                OWN, region, anchor, bypass, 120, severity, collapsed, ShieldColour.DEFAULT, TICK, 1L);
    }

    private static ShieldFailureEvent failure(ShieldRegion region, ShieldFailureEvent.Kind kind) {
        return new ShieldFailureEvent(OWN, region, kind, Optional.empty(), Optional.empty(), TICK);
    }

    private static DamagePlan contact(List<BlockMutation> mutations, List<BlockIntegrityChange> dents) {
        return new DamagePlan(DamagePlan.SCHEMA_VERSION, new ShipHandle(OWN, ShipEpoch.INITIAL), 8L, 8L,
                DamageKind.CONTACT, "collision:ce-1-1:1", mutations, List.of(), dents, List.of(),
                EnergyAccount.afterShield(1, 0, 0), new SplitObservation(PartitionVerdict.CONNECTED, 0, 1), List.of(),
                List.of(), false);
    }

    private static DamagePlan plan(List<BlockMutation> mutations) {
        return new DamagePlan(
                DamagePlan.SCHEMA_VERSION,
                new ShipHandle(OWN, ShipEpoch.INITIAL),
                7L,
                7L,
                DamageKind.BLAST,
                "weapon:impact:7",
                mutations,
                List.of(),
                List.of(),
                EnergyAccount.afterShield(1, 0, 0),
                new SplitObservation(PartitionVerdict.CONNECTED, 0, 1),
                List.of(),
                List.of(),
                false);
    }

    private static LockChangeEvent lock(ObserverId observer, LockState from, LockState to) {
        return new LockChangeEvent(
                observer, OWN, new ContactToken(9L), from, to, LockCause.SIGNAL_LOST, 0,
                InterferenceBand.NONE, TICK);
    }

    private static ProjectileLaunchEvent launch(ProjectileKey key) {
        return new ProjectileLaunchEvent(
                key, new DimensionKey("minecraft", "overworld"), MunitionKind.TORPEDO,
                new WorldPoint(0, 64, 0), new WorldVector(0, 0, 30), TICK);
    }
}

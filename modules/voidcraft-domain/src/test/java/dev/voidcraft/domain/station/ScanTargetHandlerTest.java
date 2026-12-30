package dev.voidcraft.domain.station;

import static dev.voidcraft.domain.sensor.SweepFixtures.OBSERVER_SHIP;
import static dev.voidcraft.domain.sensor.SweepFixtures.TARGET_SHIP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentCommandOrigin;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.sensor.SweepFixtures;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.LeaseEndReason;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.HullArea;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Plan 3.9 R3. These commands drive the actual power, sweep, observer and designation paths. */
class ScanTargetHandlerTest {

    private static final TickStamp NOW = new TickStamp(100);
    private static final ShipHandle HULL = new ShipHandle(OBSERVER_SHIP, ShipEpoch.INITIAL);
    private static final ObserverId FIRST = new ObserverId(1);
    private final SweepFixtures.World world = new SweepFixtures.World();
    private final ComponentRecord dish = SweepFixtures.surveyArray(world.registry, OBSERVER_SHIP, SensorMode.ACTIVE);
    private final TargetDesignationRegistry targets = new TargetDesignationRegistry();
    private final ScanTargetHandler scans = new ScanTargetHandler(
            world.suites, world.sweep.runtime(), world.ledger, targets);

    ScanTargetHandlerTest() {
        world.world.at(OBSERVER_SHIP, new WorldPoint(0, 64, 0));
        world.world.present(SweepFixtures.candidate(TARGET_SHIP, new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
        for (long id = 1; id <= 2; id++) {
            world.ledger.register(SweepFixtures.observer(id, OBSERVER_SHIP, StationRoles.TACTICAL));
        }
        world.run(1, 98);
        for (long id = 1; id <= 2; id++) {
            ContactRecord held = contact(new ObserverId(id));
            targets.designate(new ObserverId(id), TargetDesignation.ofHull(held.token(), NOW));
        }
    }

    private ContactRecord contact(ObserverId observer) {
        return world.ledger.knowledgeOf(observer).orElseThrow().of(TARGET_SHIP).orElseThrow();
    }

    private static AdmittedCommand command(long id, StationRole role, CommandTarget target, SensorMode mode) {
        SessionKey key = new SessionKey(id, 1);
        StationId station = new StationId(id);
        ActorKey actor = new ActorKey(id);
        StationSession session = new StationSession(key, actor, OBSERVER_SHIP, station, role,
                StationAccessMode.PHYSICAL, SessionState.OPEN, 1, NOW.tick());
        ControlLease lease = new ControlLease(id, OBSERVER_SHIP, station, role, key, actor,
                ControlSharing.EXCLUSIVE, 1, 1000);
        var kind = role.equals(StationRoles.SCIENCE)
                ? StationCommandKinds.SENSOR_SET_MODE : StationCommandKinds.SENSOR_SCAN_TARGET;
        return new AdmittedCommand(new CommandEnvelope(key, 1, kind, HULL, station, target,
                new CommandPayload.SensorModePayload(mode)), session, lease, NOW);
    }

    private static AdmittedCommand scan(long id) {
        return command(id, StationRoles.TACTICAL, CommandTarget.NONE, SensorMode.FOCUSED);
    }

    private SensorMode mode() {
        return world.suites.contributionsOf(OBSERVER_SHIP, world.sweep.runtime()).stream()
                .filter(array -> array.key().equals(dish.key())).findFirst().orElseThrow().state().mode();
    }

    private static AdmittedCommand region(long id, StationRole role, long token, AimSpec aim) {
        var base = command(id, role, CommandTarget.NONE, SensorMode.FOCUSED);
        return new AdmittedCommand(new CommandEnvelope(base.session().key(), 1,
                StationCommandKinds.SENSOR_SET_SCAN_FOCUS, HULL, base.session().station(), CommandTarget.NONE,
                new CommandPayload.TargetSelectionPayload(token, aim)), base.session(), base.lease(), NOW);
    }

    @Test
    void scienceChoosesItsContactAndAreaOnlyWhileSeatedAndEntitled() {
        var focus = new ScanFocusHandler(world.ledger, world.sweep);
        assertTrue(StationCommandKinds.registered().contains(focus.kind()));
        assertEquals(CommandDomain.SENSORS, focus.kind().domain());
        AimSpec area = new AimSpec.Area(HullArea.STERN_UPPER);
        assertFalse(focus.accepts(new CommandPayload.TargetSelectionPayload(1, new AimSpec.Subsystem(0)),
                CommandTarget.NONE));
        assertFalse(focus.accepts(new CommandPayload.TargetSelectionPayload(1, area),
                new CommandTarget.OnComponent(dish.key())));
        assertEquals(StationFaultCode.TARGET_UNAVAILABLE,
                focus.apply(region(1, StationRoles.TACTICAL, contact(FIRST).token().value(), area))
                        .orElseThrow().code());
        world.ledger.register(SweepFixtures.observer(3, OBSERVER_SHIP, StationRoles.SCIENCE));
        world.run(100, 50);
        long token = contact(new ObserverId(3)).token().value();
        var select = region(3, StationRoles.SCIENCE, token, area);
        var clear = region(3, StationRoles.SCIENCE, token, AimSpec.centre());
        assertTrue(focus.accepts(select.envelope().payload(), CommandTarget.NONE));
        assertTrue(focus.apply(select).isEmpty());
        var pending = world.sweep.scanFocus(new ObserverId(3), OBSERVER_SHIP).orElseThrow();
        assertEquals(HullArea.STERN_UPPER, pending.area());
        assertEquals(dev.voidcraft.model.sensor.ScanFocusReadout.Phase.WAITING, pending.phase());
        assertTrue(world.sweep.scanFocus(FIRST, OBSERVER_SHIP).isEmpty());
        assertTrue(world.sweep.scanFocus(new ObserverId(3), TARGET_SHIP).isEmpty());
        assertEquals(StationFaultCode.TARGET_UNAVAILABLE,
                focus.apply(region(3, StationRoles.SCIENCE, token + 1, area)).orElseThrow().code());
        assertTrue(focus.apply(clear).isEmpty());
        assertTrue(focus.apply(select).isEmpty());
        focus.onLeaseEnded(select.lease(), LeaseEndReason.TRANSFERRED, HULL, NOW);
        assertTrue(world.sweep.scanFocus(new ObserverId(3), OBSERVER_SHIP).isEmpty());
        assertEquals(StationFaultCode.TARGET_UNAVAILABLE, focus.apply(clear).orElseThrow().code());
    }

    @Test
    void onlyAServerResolvedFocusCommandIsAllowed() {
        assertTrue(StationCommandKinds.registered().contains(scans.kind()));
        assertEquals(CommandDomain.WEAPONS, scans.kind().domain());
        assertTrue(scans.accepts(scan(1).envelope().payload(), CommandTarget.NONE));
        assertFalse(scans.accepts(scan(1).envelope().payload(), new CommandTarget.OnComponent(dish.key())));
        assertFalse(scans.accepts(new CommandPayload.SensorModePayload(SensorMode.ACTIVE), CommandTarget.NONE));
        targets.clear(FIRST);
        assertEquals(StationFaultCode.TARGET_UNAVAILABLE, scans.apply(scan(1)).orElseThrow().code());
        assertEquals(SensorMode.ACTIVE, mode());
    }

    @Test
    void emptyScienceSeatFocusesOffAxisOnTheDesignatedEstimateOnlyAndReleaseIsFinal() {
        assertTrue(scans.apply(scan(1)).isEmpty());
        assertEquals(SensorMode.FOCUSED, mode());
        assertEquals(SensorMode.ACTIVE, ((SensorExtension) world.registry.get(dish.key(), OBSERVER_SHIP)
                .orElseThrow().extension().orElseThrow()).mode());
        // Move our ship sideways so the designated contact lies well outside the fixed forward cone.
        world.world.at(OBSERVER_SHIP, new WorldPoint(350, 64, 0));
        world.world.present(SweepFixtures.candidate(SweepFixtures.ALLY_SHIP, new WorldPoint(-70, 64, -160),
                EmissionProfile.SILENT));
        world.run(100, 65);
        assertTrue(contact(FIRST).lastObserved().tick() >= 100);
        assertTrue(world.ledger.knowledgeOf(FIRST).orElseThrow().of(SweepFixtures.ALLY_SHIP).isEmpty());
        targets.clear(FIRST);
        targets.designate(FIRST, TargetDesignation.ofHull(contact(FIRST).token(), NOW));
        world.run(165, 1);
        assertEquals(SensorMode.ACTIVE, mode());
    }

    @Test
    void twoOperatorsCannotBorrowTheSameArrayAndStaleRevocationCannotCancelANewLoan() {
        assertTrue(scans.apply(scan(1)).isEmpty());
        assertTrue(scans.apply(scan(1)).isEmpty());
        assertEquals(StationFaultCode.COMPONENT_UNAVAILABLE, scans.apply(scan(2)).orElseThrow().code());
        scans.onLeaseEnded(scan(1).lease(), LeaseEndReason.TAKEN_OVER, HULL, NOW);
        assertEquals(SensorMode.ACTIVE, mode());
        assertTrue(scans.apply(scan(2)).isEmpty());
        scans.onLeaseEnded(scan(1).lease(), LeaseEndReason.TIMED_OUT, HULL, NOW);
        assertEquals(SensorMode.FOCUSED, mode());
    }

    @Test
    void oneArrayPerSeatEvenWhenALowerNumberedDishComesBack() {
        var second = SweepFixtures.install(world.registry, OBSERVER_SHIP, SensorTypes.SURVEY_ARRAY,
                new BlockCell(1, 0, 4), new ModelVector(0, 0, -1), new ComponentHealth(100, 100),
                Optional.of(new SensorExtension(SensorTypes.SURVEY_ARRAY, SensorMode.PASSIVE)));
        world.power.shed(dish.key());
        assertTrue(scans.apply(scan(1)).isEmpty());
        world.power.restore(dish.key());
        assertTrue(scans.apply(scan(1)).isEmpty());
        assertEquals(SensorMode.ACTIVE, mode());
        assertTrue(scans.apply(scan(2)).isEmpty());
        assertEquals(SensorMode.FOCUSED, mode());
        targets.clear(FIRST);
        assertEquals(SensorMode.FOCUSED, mode());
        assertEquals(SensorMode.PASSIVE, world.suites.contributionsOf(OBSERVER_SHIP, world.sweep.runtime()).stream()
                .filter(array -> array.key().equals(second.key())).findFirst().orElseThrow().state().mode());
    }

    @Test
    void focusIsResolvedOncePerSweepInsteadOfOncePerCandidate() {
        var loans = world.sweep.runtime().surveyLoans();
        AtomicInteger resolutions = new AtomicInteger();
        assertTrue(loans.borrow(dish.key(), FIRST, scan(1).lease(), () -> {
            resolutions.incrementAndGet();
            return Optional.of(contact(FIRST));
        }));
        world.run(100, 1);
        int atSweep = resolutions.get();
        assertTrue(atSweep > 0);
        for (int i = 0; i < 100; i++) {
            assertTrue(loans.focusOf(dish.key()).isPresent());
        }
        assertEquals(atSweep, resolutions.get());
    }

    @Test
    void scienceReclaimsEvenByRepeatingAnExistingOrder() {
        var science = new SensorModeHandler(world.registry, world.commands,
                world.sweep.runtime().surveyLoans()::reclaim);
        for (SensorMode next : new SensorMode[] {SensorMode.ACTIVE, SensorMode.PASSIVE}) {
            assertTrue(scans.apply(scan(1)).isEmpty());
            assertTrue(science.apply(command(3, StationRoles.SCIENCE,
                    new CommandTarget.OnComponent(dish.key()), next)).isEmpty());
            assertEquals(next, mode());
            scans.onLeaseEnded(scan(1).lease(), LeaseEndReason.TRANSFERRED, HULL, NOW);
            assertEquals(next, mode());
        }
    }

    @Test
    void retiringAHullForgetsItsLoansEvenWithoutAnotherSweep() {
        assertTrue(scans.apply(scan(1)).isEmpty());
        world.sweep.runtime().forgetShip(OBSERVER_SHIP);
        assertTrue(world.sweep.runtime().surveyLoans().focusOf(dish.key()).isEmpty());
    }

    @Test
    void lostContactEndsFocusWithoutChangingTheDesignation() {
        assertTrue(scans.apply(scan(1)).isEmpty());
        world.ledger.knowledgeOf(FIRST).orElseThrow().put(contact(FIRST).inState(ContactState.LOST), NOW);
        world.run(100, 1);
        assertEquals(SensorMode.ACTIVE, mode());
        assertEquals(StationFaultCode.TARGET_UNAVAILABLE, scans.apply(scan(1)).orElseThrow().code());
    }

    @Test
    void powerLossAndDestructionReleaseAndSearchArraysCannotSubstitute() {
        SweepFixtures.searchArray(world.registry, OBSERVER_SHIP, SensorMode.ACTIVE);
        assertTrue(scans.apply(scan(1)).isEmpty());
        world.power.shed(dish.key());
        world.run(100, 1);
        assertEquals(StationFaultCode.COMPONENT_UNAVAILABLE, scans.apply(scan(2)).orElseThrow().code());
        world.power.restore(dish.key());
        assertEquals(SensorMode.ACTIVE, mode());
        assertTrue(scans.apply(scan(2)).isEmpty());
        assertTrue(world.commands.remove(ComponentCommandOrigin.SERVER, dish.key(), OBSERVER_SHIP, dish.revision(),
                ComponentCause.EXPLICIT_MUTATION, NOW).isAvailable());
        world.run(101, 1);
        assertTrue(world.sweep.runtime().surveyLoans().focusOf(dish.key()).isEmpty());
        assertEquals(StationFaultCode.COMPONENT_UNAVAILABLE, scans.apply(scan(1)).orElseThrow().code());
    }
}

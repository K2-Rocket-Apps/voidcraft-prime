package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.navigation.NavTargetRegistry;
import dev.voidcraft.domain.navigation.NavigableContacts;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.sensor.SweepFixtures;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.helm.HelmThrottle;
import dev.voidcraft.model.power.PowerDistribution;
import dev.voidcraft.model.power.PowerFamily;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #283's three Helm kinds through the shared station pipeline: the throttle, the autopilot and
 * the Helm's own navigation target (ADR-0077).
 */
class HelmNavigationStationTest {

    @Nested
    @DisplayName("authority: only the Helm's leaseholder moves the lever or the autopilot")
    class Authority {

        private static final ActorKey PILOT = new ActorKey(7);
        private static final ActorKey RELIEF = new ActorKey(8);
        private static final ActorKey GUNNER = new ActorKey(9);
        private static final SessionKey PILOT_SESSION = new SessionKey(100, 1);
        private static final SessionKey RELIEF_SESSION = new SessionKey(200, 1);
        private static final SessionKey GUNNER_SESSION = new SessionKey(300, 1);
        private static final BlockCell SECOND_HELM = new BlockCell(4, 0, 0);
        private static final BlockCell TACTICAL = new BlockCell(2, 0, 0);

        private final ShipKey ship = new ShipKey(1);
        private final ShipHandle handle = new ShipHandle(ship, ShipEpoch.INITIAL.next());
        private HelmSystem helm;
        private StationProtocol protocol;
        private StationCommandBus bus;
        private StationDescriptor helmStation;
        private StationDescriptor secondHelm;
        private StationDescriptor tacticalStation;
        private long tick = 1L;
        private long sequence;

        @BeforeEach
        void setUp() {
            ComponentRegistry components = new ComponentRegistry(ThrusterTypes.catalog());
            PropulsionSystem propulsion = new PropulsionSystem(components);
            helm = new HelmSystem(propulsion, new PropulsionCommands(propulsion, components));
            HelmCommands helmCommands = new HelmCommands(helm);
            StationTestSupport.MovableCrew crew = new StationTestSupport.MovableCrew();
            StationRegistry stations = new StationRegistry();
            protocol = new StationProtocol(stations, StationPolicy.standard(), StationPermissions.standard(), crew);
            protocol.addLeaseListener(new HelmLeaseBridge(helmCommands, StationRoles.HELM));
            KnowledgeLedger ledger = SweepFixtures.ledger();
            NavigableContacts contacts = new NavigableContacts(ledger, new NavTargetRegistry());
            bus = new StationCommandBus(protocol, StationCommandKinds.registered());
            bus.register(new HelmIntentHandler(helmCommands));
            bus.register(new HelmThrottleHandler(helmCommands));
            bus.register(new HelmPowerDistributionHandler(helmCommands));
            bus.register(new HelmVerticalModeHandler(helmCommands));
            bus.register(new AutopilotHandler(helmCommands, ObserverDirectory.ofLedger(ledger), contacts));
            bus.register(new NavTargetHandler(ObserverDirectory.ofLedger(ledger), contacts));
            for (StationCommandKind kind : StationCommandKinds.registered()) {
                if (!List.of(StationCommandKinds.HELM_SET_INTENT, StationCommandKinds.HELM_SET_THROTTLE,
                        StationCommandKinds.NAV_SET_AUTOPILOT, StationCommandKinds.NAV_SET_TARGET,
                        StationCommandKinds.HELM_SET_POWER_DISTRIBUTION,
                        StationCommandKinds.HELM_SET_VERTICAL_MODE).contains(kind)) {
                    bus.register(StationTestSupport.unexercised(kind));
                }
            }
            bus.start();
            protocol.observe(handle);
            helm.onLifecycleTransition(new ShipLifecycleTransition(
                    new ShipHandle(ship, ShipEpoch.INITIAL), handle, ShipLifecycleState.DISCOVERED,
                    ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()));
            helmStation = stations.bind(ship, StationRoles.HELM, StationTestSupport.BRIDGE,
                    ControlSharing.EXCLUSIVE, stamp());
            secondHelm = stations.bind(ship, StationRoles.HELM, SECOND_HELM, ControlSharing.EXCLUSIVE, stamp());
            tacticalStation = stations.bind(ship, StationRoles.TACTICAL, TACTICAL, ControlSharing.SHARED, stamp());
            crew.place(PILOT, StationTestSupport.BRIDGE);
            crew.place(RELIEF, SECOND_HELM);
            crew.place(GUNNER, TACTICAL);
        }

        private TickStamp stamp() {
            return new TickStamp(tick++);
        }

        private void seat(SessionKey key, ActorKey actor, StationDescriptor station, boolean lease) {
            protocol.openSession(key, actor, handle, station.id(), StationAccessMode.PHYSICAL, stamp()).orElseThrow();
            if (lease) {
                protocol.acquire(key, stamp()).orElseThrow();
            }
        }

        private CommandAcknowledgement send(
                SessionKey session, StationDescriptor station, StationCommandKind kind, CommandPayload payload) {
            TickStamp now = stamp();
            CommandAcknowledgement submitted = bus.submit(new CommandEnvelope(
                    session, ++sequence, kind, handle, station.id(), CommandTarget.NONE, payload), now);
            if (submitted.status() != CommandStatus.ACCEPTED) {
                return submitted;
            }
            List<CommandAcknowledgement> drained = bus.drain(now);
            return drained.get(drained.size() - 1);
        }

        private static CommandPayload step(int permille) {
            return new CommandPayload.HelmThrottlePayload(permille, true);
        }

        @Test
        @DisplayName("the leaseholder's −10 and +1 steps move the lever; two steps in one tick are both applied")
        void theLeaseholderMovesTheLever() {
            seat(PILOT_SESSION, PILOT, helmStation, true);
            assertEquals(CommandStatus.APPLIED,
                    send(PILOT_SESSION, helmStation, StationCommandKinds.HELM_SET_THROTTLE, step(-100)).status());
            assertEquals(900, helm.throttleOf(ship).permille());
            TickStamp now = stamp();
            bus.submit(new CommandEnvelope(PILOT_SESSION, ++sequence, StationCommandKinds.HELM_SET_THROTTLE,
                    handle, helmStation.id(), CommandTarget.NONE, step(-100)), now);
            bus.submit(new CommandEnvelope(PILOT_SESSION, ++sequence, StationCommandKinds.HELM_SET_THROTTLE,
                    handle, helmStation.id(), CommandTarget.NONE, step(10)), now);
            assertTrue(bus.drain(now).stream().allMatch(ack -> ack.status() == CommandStatus.APPLIED));
            assertEquals(810, helm.throttleOf(ship).permille(), "an action: neither step was coalesced away");
            assertEquals(CommandStatus.APPLIED, send(PILOT_SESSION, helmStation, StationCommandKinds.HELM_SET_THROTTLE,
                    new CommandPayload.HelmThrottlePayload(HelmThrottle.MAX_PERMILLE, false)).status());
            assertEquals(HelmThrottle.FULL, helm.throttleOf(ship));
        }

        private static CommandPayload power(PowerFamily family, int pips) {
            return new CommandPayload.PowerDistributionPayload(Optional.of(family), pips);
        }

        @Test
        @DisplayName("ADR-0098: the leaseholder moves the power pips; two moves in one tick are both applied")
        void theLeaseholderMovesThePowerPips() {
            seat(PILOT_SESSION, PILOT, helmStation, true);
            assertEquals(PowerDistribution.BALANCED, helm.distributionOf(ship));
            assertEquals(CommandStatus.APPLIED, send(PILOT_SESSION, helmStation,
                    StationCommandKinds.HELM_SET_POWER_DISTRIBUTION, power(PowerFamily.SHIELDS, 8)).status());
            assertEquals(new PowerDistribution(2, 8, 2), helm.distributionOf(ship));
            TickStamp now = stamp();
            bus.submit(new CommandEnvelope(PILOT_SESSION, ++sequence, StationCommandKinds.HELM_SET_POWER_DISTRIBUTION,
                    handle, helmStation.id(), CommandTarget.NONE, power(PowerFamily.ENGINES, 6)), now);
            bus.submit(new CommandEnvelope(PILOT_SESSION, ++sequence, StationCommandKinds.HELM_SET_POWER_DISTRIBUTION,
                    handle, helmStation.id(), CommandTarget.NONE, power(PowerFamily.WEAPONS, 3)), now);
            assertTrue(bus.drain(now).stream().allMatch(ack -> ack.status() == CommandStatus.APPLIED));
            assertEquals(new PowerDistribution(5, 4, 3), helm.distributionOf(ship),
                    "an action: engines to six made it 6/4/2, then weapons to three took from both in proportion");
            assertEquals(CommandStatus.APPLIED, send(PILOT_SESSION, helmStation,
                    StationCommandKinds.HELM_SET_POWER_DISTRIBUTION,
                    CommandPayload.PowerDistributionPayload.balance()).status());
            assertEquals(PowerDistribution.BALANCED, helm.distributionOf(ship));
        }

        @Test
        @DisplayName("ADR-0098: without the lease, or from Tactical, the power pips do not move")
        void onlyTheLeaseholderMovesThePowerPips() {
            seat(PILOT_SESSION, PILOT, helmStation, false);
            assertEquals(StationFaultCode.NO_CONTROL_LEASE, send(PILOT_SESSION, helmStation,
                    StationCommandKinds.HELM_SET_POWER_DISTRIBUTION, power(PowerFamily.WEAPONS, 8))
                    .reason().orElseThrow());
            seat(GUNNER_SESSION, GUNNER, tacticalStation, true);
            assertEquals(StationFaultCode.NO_PERMISSION, send(GUNNER_SESSION, tacticalStation,
                    StationCommandKinds.HELM_SET_POWER_DISTRIBUTION, power(PowerFamily.WEAPONS, 8))
                    .reason().orElseThrow());
            assertEquals(PowerDistribution.BALANCED, helm.distributionOf(ship));
        }

        @Test
        @DisplayName("ADR-0064 Amendment 1: the leaseholder toggles FINE hover; two toggles in a tick are both applied")
        void theLeaseholderTogglesFineHover() {
            seat(PILOT_SESSION, PILOT, helmStation, true);
            assertEquals(dev.voidcraft.model.helm.HoverVertical.FINE, helm.verticalOf(ship),
                    "every Helm starts FINE");
            assertEquals(CommandStatus.APPLIED, send(PILOT_SESSION, helmStation,
                    StationCommandKinds.HELM_SET_VERTICAL_MODE, CommandPayload.HelmVerticalPayload.toggle()).status());
            assertEquals(dev.voidcraft.model.helm.HoverVertical.FULL, helm.verticalOf(ship));
            TickStamp now = stamp();
            for (int press = 0; press < 2; press++) {
                bus.submit(new CommandEnvelope(PILOT_SESSION, ++sequence, StationCommandKinds.HELM_SET_VERTICAL_MODE,
                        handle, helmStation.id(), CommandTarget.NONE, CommandPayload.HelmVerticalPayload.toggle()),
                        now);
            }
            assertTrue(bus.drain(now).stream().allMatch(ack -> ack.status() == CommandStatus.APPLIED));
            assertEquals(dev.voidcraft.model.helm.HoverVertical.FULL, helm.verticalOf(ship), "an action: two toggles");
            assertEquals(CommandStatus.APPLIED, send(PILOT_SESSION, helmStation,
                    StationCommandKinds.HELM_SET_VERTICAL_MODE,
                    new CommandPayload.HelmVerticalPayload(Optional.of(dev.voidcraft.model.helm.HoverVertical.FINE)))
                    .status());
            assertEquals(dev.voidcraft.model.helm.HoverVertical.FINE, helm.verticalOf(ship));
        }

        @Test
        @DisplayName("ADR-0064 Amendment 1: without the lease, or from Tactical, FINE hover does not change")
        void onlyTheLeaseholderTogglesFineHover() {
            seat(PILOT_SESSION, PILOT, helmStation, false);
            assertEquals(StationFaultCode.NO_CONTROL_LEASE, send(PILOT_SESSION, helmStation,
                    StationCommandKinds.HELM_SET_VERTICAL_MODE, CommandPayload.HelmVerticalPayload.toggle())
                    .reason().orElseThrow());
            seat(GUNNER_SESSION, GUNNER, tacticalStation, true);
            assertEquals(StationFaultCode.NO_PERMISSION, send(GUNNER_SESSION, tacticalStation,
                    StationCommandKinds.HELM_SET_VERTICAL_MODE, CommandPayload.HelmVerticalPayload.toggle())
                    .reason().orElseThrow());
            assertEquals(dev.voidcraft.model.helm.HoverVertical.FINE, helm.verticalOf(ship));
        }

        @Test
        @DisplayName("the leaseholder engages and releases the autopilot through the pipeline")
        void theLeaseholderEngagesTheAutopilot() {
            seat(PILOT_SESSION, PILOT, helmStation, true);
            assertEquals(CommandStatus.APPLIED, send(PILOT_SESSION, helmStation, StationCommandKinds.NAV_SET_AUTOPILOT,
                    new CommandPayload.AutopilotPayload(AutopilotOrder.goTo(new WorldPoint(10, 80, 90)))).status());
            assertEquals(AutopilotMode.GOTO, helm.autopilotOf(ship).mode());
            assertEquals(CommandStatus.APPLIED, send(PILOT_SESSION, helmStation, StationCommandKinds.NAV_SET_AUTOPILOT,
                    new CommandPayload.AutopilotPayload(AutopilotOrder.OFF)).status());
            assertFalse(helm.autopilotOf(ship).engaged());
        }

        @Test
        @DisplayName("a seat at the Helm without its lease is refused NO_CONTROL_LEASE and changes nothing")
        void noLeaseNoLever() {
            seat(PILOT_SESSION, PILOT, helmStation, false);
            assertEquals(StationFaultCode.NO_CONTROL_LEASE,
                    send(PILOT_SESSION, helmStation, StationCommandKinds.HELM_SET_THROTTLE, step(-500))
                            .reason().orElseThrow());
            assertEquals(StationFaultCode.NO_CONTROL_LEASE, send(PILOT_SESSION, helmStation,
                    StationCommandKinds.NAV_SET_AUTOPILOT, new CommandPayload.AutopilotPayload(AutopilotOrder.HOLD))
                    .reason().orElseThrow());
            assertEquals(HelmThrottle.FULL, helm.throttleOf(ship));
            assertFalse(helm.autopilotOf(ship).engaged());
        }

        @Test
        @DisplayName("a second Helm console's leaseholder does not hold flight control, so it is refused too")
        void aSecondHelmIsNotTheLeaseholderOfFlight() {
            seat(PILOT_SESSION, PILOT, helmStation, true);
            seat(RELIEF_SESSION, RELIEF, secondHelm, true);
            assertEquals(StationFaultCode.NO_CONTROL_LEASE,
                    send(RELIEF_SESSION, secondHelm, StationCommandKinds.HELM_SET_THROTTLE, step(-500))
                            .reason().orElseThrow());
            assertEquals(StationFaultCode.NO_CONTROL_LEASE, send(RELIEF_SESSION, secondHelm,
                    StationCommandKinds.NAV_SET_AUTOPILOT, new CommandPayload.AutopilotPayload(AutopilotOrder.HOLD))
                    .reason().orElseThrow());
            assertEquals(HelmThrottle.FULL, helm.throttleOf(ship));
            assertFalse(helm.autopilotOf(ship).engaged());
        }

        @Test
        @DisplayName("Tactical holds neither FLIGHT nor NAVIGATION: its throttle, autopilot and nav target are refused")
        void tacticalHasNoPermission() {
            seat(GUNNER_SESSION, GUNNER, tacticalStation, true);
            assertEquals(StationFaultCode.NO_PERMISSION,
                    send(GUNNER_SESSION, tacticalStation, StationCommandKinds.HELM_SET_THROTTLE, step(-500))
                            .reason().orElseThrow());
            assertEquals(StationFaultCode.NO_PERMISSION, send(GUNNER_SESSION, tacticalStation,
                    StationCommandKinds.NAV_SET_AUTOPILOT, new CommandPayload.AutopilotPayload(AutopilotOrder.HOLD))
                    .reason().orElseThrow());
            assertEquals(StationFaultCode.NO_PERMISSION, send(GUNNER_SESSION, tacticalStation,
                    StationCommandKinds.NAV_SET_TARGET, new CommandPayload.NavTargetPayload(OptionalLong.of(5L)))
                    .reason().orElseThrow());
        }

        @Test
        @DisplayName("an APPROACH with no navigation target selected is refused TARGET_UNAVAILABLE")
        void approachNeedsATarget() {
            seat(PILOT_SESSION, PILOT, helmStation, true);
            assertEquals(StationFaultCode.TARGET_UNAVAILABLE, send(PILOT_SESSION, helmStation,
                    StationCommandKinds.NAV_SET_AUTOPILOT,
                    new CommandPayload.AutopilotPayload(AutopilotOrder.approach(60))).reason().orElseThrow());
            assertFalse(helm.autopilotOf(ship).engaged());
        }
    }

    @Nested
    @DisplayName("the Helm's own navigation target, from its own knowledge")
    class NavigationTarget {

        private static final TickStamp TICK = new TickStamp(410L);
        private static final StationId STATION = new StationId(3L);

        private SweepFixtures.World analysed(long id, StationRole role) {
            SweepFixtures.World fixture = new SweepFixtures.World();
            SweepFixtures.surveyArray(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
            SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
            fixture.shields.put(SweepFixtures.TARGET_SHIP, SweepFixtures.shields(SweepFixtures.TARGET_SHIP));
            fixture.world.at(SweepFixtures.OBSERVER_SHIP, new WorldPoint(0, 64, 0));
            fixture.world.present(SweepFixtures.candidate(
                    SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
            fixture.ledger.register(SweepFixtures.observer(id, SweepFixtures.OBSERVER_SHIP, role));
            fixture.run(10L, 400);
            return fixture;
        }

        private AdmittedCommand command(
                long actorId, StationRole role, CommandPayload payload, StationCommandKind kind) {
            ActorKey actor = new ActorKey(actorId);
            SessionKey key = new SessionKey(actorId, 1L);
            StationSession session = new StationSession(key, actor, SweepFixtures.OBSERVER_SHIP, STATION, role,
                    StationAccessMode.PHYSICAL, SessionState.OPEN, 1L, TICK.tick());
            ControlLease lease = new ControlLease(1L, SweepFixtures.OBSERVER_SHIP, STATION, role, key, actor,
                    ControlSharing.EXCLUSIVE, 1L, 1000L);
            return new AdmittedCommand(new CommandEnvelope(key, 1L, kind,
                    new ShipHandle(SweepFixtures.OBSERVER_SHIP, ShipEpoch.INITIAL), STATION, CommandTarget.NONE,
                    payload), session, lease, TICK);
        }

        private ContactRecord contact(SweepFixtures.World fixture, long observer) {
            return fixture.ledger.knowledgeOf(new ObserverId(observer)).orElseThrow()
                    .of(SweepFixtures.TARGET_SHIP).orElseThrow();
        }

        @Test
        @DisplayName("a Helm seat selects one of its own navigable contacts, and clears it")
        void selectAndClear() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.HELM);
            NavTargetRegistry registry = new NavTargetRegistry();
            NavTargetHandler handler = new NavTargetHandler(
                    ObserverDirectory.ofLedger(fixture.ledger), new NavigableContacts(fixture.ledger, registry));
            long token = contact(fixture, 1L).token().value();
            assertTrue(contact(fixture, 1L).tier().atLeast(ScanTier.BETTER), "classified: its position is disclosed");
            AdmittedCommand select = command(1L, StationRoles.HELM,
                    new CommandPayload.NavTargetPayload(OptionalLong.of(token)), StationCommandKinds.NAV_SET_TARGET);
            assertTrue(handler.resolveTarget(select).isEmpty());
            assertTrue(handler.apply(select).isEmpty());
            assertEquals(token, registry.of(new ObserverId(1L)).orElseThrow().value());
            assertTrue(handler.apply(command(1L, StationRoles.HELM,
                    new CommandPayload.NavTargetPayload(OptionalLong.empty()), StationCommandKinds.NAV_SET_TARGET))
                    .isEmpty());
            assertEquals(0, registry.size());
        }

        @Test
        @DisplayName("a forged token, or a seat that holds no knowledge, is refused with the one merged answer")
        void forgedTokensNameNothing() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.HELM);
            NavTargetRegistry registry = new NavTargetRegistry();
            NavTargetHandler handler = new NavTargetHandler(
                    ObserverDirectory.ofLedger(fixture.ledger), new NavigableContacts(fixture.ledger, registry));
            assertEquals(StationFaultCode.TARGET_UNAVAILABLE, handler.resolveTarget(command(1L, StationRoles.HELM,
                    new CommandPayload.NavTargetPayload(OptionalLong.of(987_654L)), StationCommandKinds.NAV_SET_TARGET))
                    .orElseThrow().code());
            long token = contact(fixture, 1L).token().value();
            // Someone else's session, even naming a real token value, resolves no seat at all.
            assertEquals(StationFaultCode.TARGET_UNAVAILABLE, handler.resolveTarget(command(2L, StationRoles.HELM,
                    new CommandPayload.NavTargetPayload(OptionalLong.of(token)), StationCommandKinds.NAV_SET_TARGET))
                    .orElseThrow().code());
            assertEquals(0, registry.size());
        }

        @Test
        @DisplayName("only a plotted contact whose position the seat was told is navigable")
        void navigableMeansPositionDisclosed() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.HELM);
            ContactRecord held = contact(fixture, 1L);
            var grants = fixture.ledger.knowledgeOf(new ObserverId(1L)).orElseThrow().context().grants();
            assertTrue(NavigableContacts.navigable(held, grants));
            assertFalse(NavigableContacts.navigable(held.shedTo(ScanTier.BASIC), grants),
                    "a detection tells a bearing and a range band, nothing to fly to");
            assertFalse(NavigableContacts.navigable(held.inState(ContactState.LOST), grants),
                    "a lost contact is not plotted");
        }

        @Test
        @DisplayName("Next contact steps through the seat's own navigable contacts; the fix is its own belief")
        void nextAndFix() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.HELM);
            NavTargetRegistry registry = new NavTargetRegistry();
            NavigableContacts contacts = new NavigableContacts(fixture.ledger, registry);
            ContactRecord held = contact(fixture, 1L);
            assertEquals(Optional.of(held.token().value()),
                    contacts.next(new SessionKey(1L, 1L), SweepFixtures.OBSERVER_SHIP, StationRoles.HELM));
            assertTrue(contacts.next(new SessionKey(1L, 1L), SweepFixtures.OBSERVER_SHIP, StationRoles.TACTICAL)
                    .isEmpty(), "the seat's knowledge answers only for its own role");
            var fix = contacts.fixOf(new dev.voidcraft.model.helm.AutopilotTarget(new ObserverId(1L), held.token()),
                    TICK).orElseThrow();
            assertEquals(held.estimate().position(), fix.position(), "the belief, not the transform");
            registry.select(new ObserverId(1L), held.token());
            var selection = contacts.selection(new SessionKey(1L, 1L), SweepFixtures.OBSERVER_SHIP,
                    StationRoles.HELM, new WorldPoint(0, 64, 0)).orElseThrow();
            assertEquals(held.estimate().position().distanceTo(new WorldPoint(0, 64, 0)),
                    selection.rangeMetres().orElseThrow(), 1e-9);
        }

        @Test
        @DisplayName("a fix carries an outline only when the seat holds her silhouette and her box")
        void theOutlineIsTheSilhouetteTheSeatHolds() {
            SweepFixtures.World fixture = analysed(1L, StationRoles.HELM);
            NavigableContacts contacts = new NavigableContacts(fixture.ledger, new NavTargetRegistry());
            ContactRecord held = contact(fixture, 1L);
            var target = new dev.voidcraft.model.helm.AutopilotTarget(new ObserverId(1L), held.token());
            java.util.List<ShipKey> asked = new java.util.ArrayList<>();
            dev.voidcraft.model.helm.HullOutline shell =
                    new dev.voidcraft.model.helm.HullOutline(4.0, new double[] {0, 0, 10});
            contacts.useOutlines((observer, ship, box, tier, observed, now) -> {
                asked.add(ship);
                return Optional.of(shell);
            });

            assertTrue(contacts.fixOf(target, TICK).orElseThrow().outline().isEmpty(), "no box, nothing to lay it on");
            contacts.useHulls(ship -> Optional.of(dev.voidcraft.model.helm.HullBox.of(
                    new dev.voidcraft.model.space.ShipFrame(new dev.voidcraft.model.space.DimensionKey("minecraft",
                            "overworld"), dev.voidcraft.model.space.ModelPoint.ORIGIN, new WorldPoint(0, 64, -200),
                            dev.voidcraft.model.space.Rotation.IDENTITY, 1.0),
                    dev.voidcraft.model.space.ModelPoint.ORIGIN, new dev.voidcraft.model.space.ModelVector(4, 4, 4))));
            boolean shown = held.believed().stream()
                    .anyMatch(field -> field.field() == dev.voidcraft.model.sensor.KnowledgeField.HULL_SILHOUETTE);
            assertFalse(shown, "the fixture's hull carries no silhouette field");
            assertTrue(contacts.fixOf(target, TICK).orElseThrow().outline().isEmpty(),
                    "a seat never told her silhouette has none to fly by");
            assertTrue(asked.isEmpty(), "and does not even ask for one: asking demands a scan");
        }
    }
}

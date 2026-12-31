package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereDiscoveryRules;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerAllocationPersistState;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The lock-off order goes through the ordinary station path: Engineering's role, its lease, its ship. */
class LifeSupportLockHandlerTest {

    private static final ActorKey CHIEF = new ActorKey(8);
    private static final SessionKey CHIEF_SESSION = new SessionKey(200, 1);
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final BlockCell ENGINE_ROOM = new BlockCell(0, 0, 20);

    private ComponentRegistry components;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private StationProtocol protocol;
    private StationCommandBus bus;
    private StationDescriptor engineering;
    private ShipHandle ship;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        AtmosphereTypes.registerInto(catalog);
        components = new ComponentRegistry(catalog);
        topology = new PowerNetworkSystem(components,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(components, topology, Optional.empty());
        components.addListener(topology);
        components.addListener(allocation);
        ship = admit(new ShipKey(1));

        StationTestSupport.MovableCrew crew = new StationTestSupport.MovableCrew();
        StationRegistry stations = new StationRegistry();
        protocol = new StationProtocol(stations, StationPolicy.standard(), StationPermissions.standard(), crew);
        protocol.observe(ship);
        engineering = stations.bind(ship.ship(), StationRoles.ENGINEERING, ENGINE_ROOM, ControlSharing.SHARED,
                stamp());
        crew.place(CHIEF, ENGINE_ROOM);
        bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        for (StationCommandKind kind : StationCommandKinds.registered()) {
            bus.register(kind.equals(StationCommandKinds.POWER_RELEASE_LIFE_SUPPORT_LOCK)
                    ? new LifeSupportLockHandler(allocation) : StationTestSupport.unexercised(kind));
        }
        bus.start();
        protocol.openSession(CHIEF_SESSION, CHIEF, ship, engineering.id(), StationAccessMode.PHYSICAL, stamp())
                .orElseThrow();
    }

    @Test
    void acceptedAtEngineeringItTurnsTheLockOff() {
        lockOnADeadPlant();
        protocol.acquire(CHIEF_SESSION, stamp()).orElseThrow();
        CommandAcknowledgement applied = order(1L);
        assertEquals(CommandStatus.APPLIED, applied.status(), applied.toString());
        solve();
        assertFalse(allocation.lifeSupportStatus(ship.ship()).active(), "the lock is off");
        assertTrue(allocation.lifeSupportStatus(ship.ship()).overridden(), "until power returns");
    }

    @Test
    void refusedWithoutTheLease() {
        lockOnADeadPlant();
        CommandAcknowledgement refused = order(1L);
        assertEquals(StationFaultCode.NO_CONTROL_LEASE, refused.reason().orElseThrow(), refused.toString());
        solve();
        assertTrue(allocation.lifeSupportStatus(ship.ship()).active(), "still locked");
    }

    @Test
    void refusedWhenNothingIsLocked() {
        protocol.acquire(CHIEF_SESSION, stamp()).orElseThrow();
        CommandAcknowledgement refused = order(1L);
        assertEquals(StationFaultCode.TARGET_UNAVAILABLE, refused.reason().orElseThrow(), refused.toString());
    }

    private CommandAcknowledgement order(long sequence) {
        TickStamp now = stamp();
        CommandAcknowledgement submitted = bus.submit(new CommandEnvelope(CHIEF_SESSION, sequence,
                StationCommandKinds.POWER_RELEASE_LIFE_SUPPORT_LOCK, ship, engineering.id(),
                new CommandTarget.OnShip(ship.ship()), new CommandPayload.LifeSupportLockReleasePayload()), now);
        if (submitted.status() != CommandStatus.ACCEPTED) {
            return submitted;
        }
        List<CommandAcknowledgement> drained = bus.drain(now);
        return drained.get(drained.size() - 1);
    }

    /** A battery and a life support unit with no plant: the first solve locks the battery for the air. */
    private void lockOnADeadPlant() {
        var battery = components.register(ship.ship(), PowerTypes.STORAGE,
                new ComponentPlacement(new BlockCell(0, 0, 0), UP), new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(PowerTypes.STORAGE, 102_400, 64, true)), ComponentCause.FIXTURE,
                stamp()).orElseThrow();
        var unit = AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK;
        var rules = new ComponentDiscoveryCatalog();
        AtmosphereDiscoveryRules.registerInto(rules);
        var found = rules.find(unit).orElseThrow().rule().discover(
                new BlockSample(new BlockCell(-1, 0, 0), unit, true, Optional.empty())).orElseThrow();
        components.registerGraded(ship.ship(), found.typeId(), found.grade(), found.placement(), found.health(),
                found.operatingState(), found.extension(), ComponentCause.FIXTURE, stamp()).orElseThrow();
        allocation.install(new PowerAllocationPersistState(ship.ship(),
                Map.of(PowerNodeId.ofComponent(battery.key()), 102_400), Map.of()));
        for (int i = 0; i < 1_000 && (topology.dirty(ship.ship()) || topology.published(ship.ship()).isEmpty()
                || topology.published(ship.ship()).orElseThrow().dirty()); i++) {
            topology.pumpTopology();
        }
        solve();
        assertTrue(allocation.lifeSupportStatus(ship.ship()).active(), "the dead plant locked the battery");
    }

    private void solve() {
        allocation.solve(new ShipHandle(ship.ship(), topology.scheduler().epoch(ship.ship())), stamp())
                .orElseThrow();
    }

    private ShipHandle admit(ShipKey key) {
        ShipHandle untracked = new ShipHandle(key, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(key, untracked.epoch().next());
        ShipHandle active = new ShipHandle(key, discovered.epoch().next());
        ShipLifecycleTransition appear = new ShipLifecycleTransition(untracked, discovered,
                ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET,
                stamp());
        ShipLifecycleTransition activate = new ShipLifecycleTransition(discovered, active,
                ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED,
                stamp());
        topology.onLifecycleTransition(appear);
        topology.onLifecycleTransition(activate);
        allocation.onLifecycleTransition(appear);
        allocation.onLifecycleTransition(activate);
        return active;
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }
}

package dev.voidcraft.replication.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.bridge.BridgeAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.contract.bridge.EngineeringStationProjection;
import dev.voidcraft.contract.bridge.HelmStationProjection;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.contract.bridge.TowState;
import dev.voidcraft.contract.helm.ControlAuthorityProjection;
import dev.voidcraft.contract.helm.KinematicsProjection;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.domain.bridge.BridgeAlertSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.condition.ShipConditionSystem;
import dev.voidcraft.domain.hazard.HazardSystem;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.repair.RepairTuning;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.DecompressionDegradeReason;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.atmosphere.DecompressionSource;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.bridge.BridgeAlert;
import dev.voidcraft.model.bridge.BridgeReadoutCadence;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.hazard.HazardKind;
import dev.voidcraft.model.hazard.HazardShipSnapshot;
import dev.voidcraft.model.hazard.HazardState;
import dev.voidcraft.model.hazard.HazardTuning;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.contract.tactical.PowerFeed;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #110: the role scoping the bridge projectors describe, driven through the production path.
 *
 * <p>Every assertion below is made on what a {@link BridgeReadoutCoordinator.Sink} was handed — the
 * transport boundary the composition root's Fabric sink sits behind — rather than on a projector's
 * return value. That distinction is the whole issue: the projectors were correct before this
 * existed, and nothing called them.
 */
class BridgeReadoutCoordinatorTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private static final long HELM_ACTOR = 101L;
    private static final long ENGINEERING_ACTOR = 102L;
    private static final long DAMAGE_CONTROL_ACTOR = 103L;
    private static final long TACTICAL_ACTOR = 104L;
    private static final long SCIENCE_ACTOR = 105L;

    private ComponentRegistry components;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private ReactorThermalSystem reactors;
    private HelmSystem helm;
    private BridgeAlertSystem alerts;
    private ShieldSystem shields;
    private HazardSystem hazards;
    private RepairSystem repairs;
    private StationRegistry registry;
    private StationProtocol protocol;
    private BridgeReadoutSources sources;
    private BridgeReadoutCoordinator coordinator;
    private ShipKey ship;
    private ShipHandle active;
    private final Map<Long, Long> sessionsByActor = new LinkedHashMap<>();
    private final Map<Long, Long> incarnationsByActor = new LinkedHashMap<>();
    private long tickCounter = 1L;
    private long nextSession = 1L;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        ThrusterTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        SensorTypes.registerInto(catalog);
        components = new ComponentRegistry(catalog);
        topology = new PowerNetworkSystem(
                components,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(components, topology);
        reactors = new ReactorThermalSystem(
                components, topology, allocation, ReactorTuning.defaults(), Optional.empty());
        allocation.governGeneration(reactors);
        components.addListener(topology);
        components.addListener(allocation);
        components.addListener(reactors);
        PropulsionSystem propulsion = new PropulsionSystem(components);
        components.addListener(propulsion);
        helm = new HelmSystem(propulsion, new PropulsionCommands(propulsion, components));

        ship = new ShipKey(1);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        active = new ShipHandle(ship, discovered.epoch().next());
        ShipLifecycleTransition appear = new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, tick());
        ShipLifecycleTransition activate = new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, tick());
        for (ShipLifecycleTransition transition : List.of(appear, activate)) {
            topology.onLifecycleTransition(transition);
            allocation.onLifecycleTransition(transition);
            reactors.onLifecycleTransition(transition);
        }
        helm.onLifecycleTransition(activate);

        ComponentRecord generator = components.register(
                ship, PowerTypes.GENERATOR, new ComponentPlacement(new BlockCell(1, 0, 0), UP),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(new dev.voidcraft.domain.power.PowerLinkExtension(
                        PowerTypes.GENERATOR, 64, 16, true)),
                ComponentCause.FIXTURE, tick()).orElseThrow();
        drainTopology();
        // Scrammed rather than merely idle: BridgeAlertSystem raises a POWER alert for a reactor
        // that is not producing, and that is the power-domain alert this test needs Engineering to
        // be shown and Damage Control not to be.
        reactors.scram(handle(), generator.key());
        TickStamp solveTick = tick();
        allocation.solve(handle(), solveTick);
        reactors.step(handle(), solveTick);
        reactors.commitQueued(handle(), solveTick);

        alerts = new BridgeAlertSystem(
                reactors,
                Optional.empty(),
                Optional.of(requested -> requested.equals(ship)
                        ? Optional.of(ventingView())
                        : Optional.empty()));

        registry = new StationRegistry();
        protocol = new StationProtocol(
                registry, StationPolicy.standard(), StationPermissions.standard(), withinReach());
        protocol.observe(active);
        // Issue #135's three new sources. shieldsSeesShieldDetailOnly, scienceSeesSensorDetailOnly,
        // and damageControlSeesTaskDetailOnly below feed shields and hazards real data through
        // their own real domain systems; repairs stays untouched by every test in this file, so a
        // minimal, real (never-reported) instance is enough — repairs.damageControlTasks answers
        // gracefully empty for a ship it was never told about, rather than throwing.
        shields = new ShieldSystem(components);
        hazards = new HazardSystem(HazardTuning.defaults());
        shields.onLifecycleTransition(appear);
        shields.onLifecycleTransition(activate);
        hazards.onLifecycleTransition(appear);
        hazards.onLifecycleTransition(activate);
        repairs = new RepairSystem(
                RepairTuning.defaults(),
                new NoOpRepairBlocks(),
                components,
                (action, task) -> Optional.empty(),
                new NoOpRepairInventory(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                () -> 1L);
        sources = new BridgeReadoutSources(
                alerts, helm, components, reactors, protocol, registry, actor -> Optional.empty(),
                shields, hazards, repairs, ship -> Optional.empty());
        coordinator = new BridgeReadoutCoordinator();
    }

    @Test
    @DisplayName("an Engineering seat is delivered power alerts and no atmosphere alerts")
    void engineeringSeesPowerAndNotAtmosphere() {
        seat(ENGINEERING_ACTOR, StationRoles.ENGINEERING, new BlockCell(5, 1, 5));
        RecordingSink sink = publish();

        BridgeReadoutProjection readout = sink.sent(ENGINEERING_ACTOR).orElseThrow();
        assertTrue(sourcesOf(readout).contains(AlertSource.POWER),
                "Engineering holds the POWER domain, so a power alert is its alert");
        assertFalse(sourcesOf(readout).contains(AlertSource.ATMOSPHERE),
                "the standard table grants Engineering nothing about compartments");
        assertTrue(readout.engineering().present(), "and its own station detail arrives filled in");
        assertFalse(readout.helm().present(), "while Helm's does not");
    }

    @Test
    @DisplayName("a Damage Control seat is delivered atmosphere alerts and no power alerts")
    void damageControlSeesAtmosphereAndNotPower() {
        seat(DAMAGE_CONTROL_ACTOR, StationRoles.DAMAGE_CONTROL, new BlockCell(6, 1, 5));
        RecordingSink sink = publish();

        BridgeReadoutProjection readout = sink.sent(DAMAGE_CONTROL_ACTOR).orElseThrow();
        assertTrue(sourcesOf(readout).contains(AlertSource.ATMOSPHERE));
        assertFalse(sourcesOf(readout).contains(AlertSource.POWER));
        assertFalse(readout.engineering().present());
        assertFalse(readout.helm().present());
    }

    @Test
    @DisplayName("a Tactical seat is delivered its own shield detail and no other role's is")
    void tacticalSeesShieldDetailOnly() {
        ComponentRecord emitter = registerShieldEmitter(new BlockCell(7, 1, 5));
        long revision = shields.snapshot(ship).orElseThrow().revision();
        shields.setEmitters(ship, revision, ShieldRegion.FORWARD, List.of(emitter.key()))
                .orElseThrow();

        seat(TACTICAL_ACTOR, StationRoles.TACTICAL, new BlockCell(7, 1, 5));
        seat(ENGINEERING_ACTOR, StationRoles.ENGINEERING, new BlockCell(5, 1, 5));
        RecordingSink sink = publish();

        BridgeReadoutProjection tactical = sink.sent(TACTICAL_ACTOR).orElseThrow();
        assertTrue(tactical.tactical().present(), "Tactical holds SHIELDS, so its own detail arrives");
        assertEquals(ShieldRegion.values().length, tactical.tactical().regions().size());

        BridgeReadoutProjection engineering = sink.sent(ENGINEERING_ACTOR).orElseThrow();
        assertFalse(engineering.tactical().present(),
                "the standard table grants Engineering nothing about shields");
    }

    @Test
    @DisplayName("a Science seat is delivered its own sensor detail and no other role's is")
    void scienceSeesSensorDetailOnly() {
        ComponentRecord array = registerSensorArray(new BlockCell(8, 1, 5), SensorMode.PASSIVE);

        seat(SCIENCE_ACTOR, StationRoles.SCIENCE, new BlockCell(8, 1, 5));
        seat(HELM_ACTOR, StationRoles.HELM, new BlockCell(4, 1, 5));
        RecordingSink sink = publish();

        BridgeReadoutProjection science = sink.sent(SCIENCE_ACTOR).orElseThrow();
        assertTrue(science.science().present(), "Science holds SENSORS, so its own detail arrives");
        assertEquals(1, science.science().arrays().size());
        assertEquals(array.key(), science.science().arrays().get(0).array());
        assertEquals(SensorMode.PASSIVE, science.science().arrays().get(0).mode());

        BridgeReadoutProjection helm = sink.sent(HELM_ACTOR).orElseThrow();
        assertFalse(helm.science().present(), "the standard table grants Helm nothing about sensors");
    }

    @Test
    @DisplayName("a Damage Control seat is delivered its own task detail and no other role's is")
    void damageControlSeesTaskDetailOnly() {
        hazards.install(new HazardShipSnapshot(
                ship,
                List.of(new HazardState(
                        HazardKind.FIRE, new BlockCell(9, 1, 5), 0.5, "fixture:fire", tick()))));
        hazards.solve(ship, tick());

        seat(DAMAGE_CONTROL_ACTOR, StationRoles.DAMAGE_CONTROL, new BlockCell(6, 1, 5));
        seat(HELM_ACTOR, StationRoles.HELM, new BlockCell(4, 1, 5));
        RecordingSink sink = publish();

        BridgeReadoutProjection damageControl = sink.sent(DAMAGE_CONTROL_ACTOR).orElseThrow();
        assertTrue(damageControl.damageControl().present(),
                "Damage Control holds DAMAGE_CONTROL, so its own detail arrives");
        assertEquals(1, damageControl.damageControl().tasks().size());

        BridgeReadoutProjection helm = sink.sent(HELM_ACTOR).orElseThrow();
        assertFalse(helm.damageControl().present(),
                "the standard table grants Helm nothing about damage control");
    }

    @Test
    @DisplayName("a Helm seat is delivered its own station detail and neither domain's alerts")
    void helmSeesFlightDetailOnly() {
        seat(HELM_ACTOR, StationRoles.HELM, new BlockCell(4, 1, 5));
        RecordingSink sink = publish();

        BridgeReadoutProjection readout = sink.sent(HELM_ACTOR).orElseThrow();
        assertTrue(readout.helm().present(), "Helm holds FLIGHT, so its station detail arrives");
        assertFalse(readout.engineering().present());
        assertTrue(readout.alerts().available(),
                "the ambient level is crew information every seat receives");
        assertTrue(readout.alerts().entries().isEmpty(),
                "but Helm is granted neither POWER nor DAMAGE_CONTROL, so it names no cause");
    }

    @Test
    @DisplayName("Issue #276: only a Helm seat is shown whether the hull tows or is held; a new state is a change")
    void theTowRowIsTheHelms() {
        Map<ShipKey, TowState> tow = new LinkedHashMap<>();
        sources = new BridgeReadoutSources(
                alerts, helm, components, reactors, protocol, registry, actor -> Optional.empty(),
                shields, hazards, repairs, hull -> Optional.empty(), Optional.empty(),
                ShipConditionSystem.BreachCells.NONE, Optional.empty(), Optional.empty(),
                hull -> tow.getOrDefault(hull, TowState.NONE));
        seat(HELM_ACTOR, StationRoles.HELM, new BlockCell(4, 1, 5));
        seat(TACTICAL_ACTOR, StationRoles.TACTICAL, new BlockCell(7, 1, 5));
        RecordingSink first = publish();
        assertEquals(TowState.NONE, first.sent(HELM_ACTOR).orElseThrow().helm().tow());
        assertFalse(first.sent(TACTICAL_ACTOR).orElseThrow().helm().present(),
                "Tactical holds no FLIGHT, so its readout has no Helm detail to carry a tow row in");
        assertEquals(0, publish(tickCounter + BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS).sends(),
                "nothing changed");

        tow.put(ship, TowState.HELD);
        RecordingSink held = publish(tickCounter + BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS);
        assertEquals(TowState.HELD, held.sent(HELM_ACTOR).orElseThrow().helm().tow(),
                "a new tow state alone is a change the pilot is sent");
        assertTrue(held.sent(TACTICAL_ACTOR).isEmpty(), "and nothing Tactical's readout draws changed");

        tow.put(ship, TowState.TOWING_AND_HELD);
        assertEquals(TowState.TOWING_AND_HELD, publish(tickCounter + BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS)
                .sent(HELM_ACTOR).orElseThrow().helm().tow());
        tow.remove(ship);
        assertEquals(TowState.NONE, publish(tickCounter + BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS)
                .sent(HELM_ACTOR).orElseThrow().helm().tow(), "and a tow ending is sent as its end");
    }

    @Test
    @DisplayName("an observer with no seat is delivered nothing at all")
    void anUnseatedObserverIsDeliveredNothing() {
        seat(ENGINEERING_ACTOR, StationRoles.ENGINEERING, new BlockCell(5, 1, 5));
        RecordingSink sink = publish();

        assertTrue(sink.sent(999L).isEmpty(),
                "an actor the station protocol has never seated is in no entitlement frame");
        assertEquals(1, sink.sends(), "and exactly the one seated crew member was delivered to");
    }

    @Test
    @DisplayName("every crew seat appears on every crew member's roster")
    void theRosterIsCrewInformation() {
        seat(HELM_ACTOR, StationRoles.HELM, new BlockCell(4, 1, 5));
        seat(ENGINEERING_ACTOR, StationRoles.ENGINEERING, new BlockCell(5, 1, 5));
        RecordingSink sink = publish();

        assertEquals(2, sink.sent(HELM_ACTOR).orElseThrow().crew().size());
        assertEquals(2, sink.sent(ENGINEERING_ACTOR).orElseThrow().crew().size());
        assertTrue(sink.sent(HELM_ACTOR).orElseThrow().control().present(),
                "and each seat is shown the control state of the station it is sitting at");
    }

    @Test
    @DisplayName("a ship that stops changing stops being published")
    void anUnchangedReadoutIsSilent() {
        seat(ENGINEERING_ACTOR, StationRoles.ENGINEERING, new BlockCell(5, 1, 5));
        RecordingSink first = publish();
        assertEquals(1, first.sends());

        RecordingSink second = publish(tickCounter + BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS);
        assertEquals(0, second.sends(),
                "nothing the seat displays changed, so a change-only channel says nothing");
        assertEquals(0, second.clears(),
                "and a silent tick is not an entitlement removal");
    }

    @Test
    @DisplayName("the interval gate bounds how often one seat can be republished")
    void theIntervalGateBoundsRepublication() {
        seat(HELM_ACTOR, StationRoles.HELM, new BlockCell(4, 1, 5));
        long start = tickCounter;
        assertEquals(1, publish(start).sends());

        for (long offset = 1; offset < BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS; offset++) {
            // Seat another crew member each tick, which genuinely changes the pilot's roster. The
            // gate must still refuse to republish the pilot, or the rate limit is decorative. The
            // newly seated member is itself a first sighting and is delivered to immediately,
            // which is why this asserts on the pilot rather than on the frame's send count.
            seat(200L + offset, StationRoles.TACTICAL, new BlockCell((int) (10 + offset), 1, 5));
            assertTrue(publish(start + offset).sent(HELM_ACTOR).isEmpty(),
                    "a changed readout inside the interval still waits for the gate");
        }
        assertTrue(publish(start + BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS)
                        .sent(HELM_ACTOR).isPresent(),
                "and is delivered on the first tick past it");
    }

    @Test
    @DisplayName("losing a seat clears the client rather than leaving privileged detail on it")
    void losingASeatClearsTheClient() {
        seat(ENGINEERING_ACTOR, StationRoles.ENGINEERING, new BlockCell(5, 1, 5));
        assertEquals(1, publish().sends());

        protocol.disconnect(new ActorKey(ENGINEERING_ACTOR), tick());
        RecordingSink sink = publish(tickCounter + BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS);

        assertEquals(1, sink.clears(), "the pair left the frame, so the client is told to forget it");
        assertEquals(0, coordinator.retainedPairs());
    }

    @Test
    @DisplayName("a disconnect makes the reconnect a full current-state delivery")
    void reconnectIsAFullDelivery() {
        seat(ENGINEERING_ACTOR, StationRoles.ENGINEERING, new BlockCell(5, 1, 5));
        assertEquals(1L, publish().sent(ENGINEERING_ACTOR).orElseThrow().stateVersion());

        coordinator.disconnect(ENGINEERING_ACTOR);
        RecordingSink sink = publish(tickCounter + BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS);

        assertEquals(1L, sink.sent(ENGINEERING_ACTOR).orElseThrow().stateVersion(),
                "a reconnected observer holds nothing, so its cursor restarts rather than counting on");
    }

    @Test
    @DisplayName("a sink that refuses a delivery leaves the cursor where it was")
    void arefusedDeliveryIsRetried() {
        seat(ENGINEERING_ACTOR, StationRoles.ENGINEERING, new BlockCell(5, 1, 5));
        RefusingSink refusing = new RefusingSink();
        coordinator.publish(sources, frame(), new TickStamp(tickCounter++), refusing);
        assertEquals(1, refusing.attempts());
        assertEquals(0, coordinator.retainedPairs());

        RecordingSink sink = publish(tickCounter + BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS);
        assertEquals(1L, sink.sent(ENGINEERING_ACTOR).orElseThrow().stateVersion(),
                "the refused delivery was never applied, so the retry is still version one");
    }

    @Test
    @DisplayName("the gate measures from the last consideration, not the last send")
    void aSuppressedTickStillClosesTheGate() {
        seat(HELM_ACTOR, StationRoles.HELM, new BlockCell(4, 1, 5));
        long start = tickCounter;
        assertEquals(1, publish(start).sends());

        // Nothing changed, so this tick is considered and suppressed rather than sent.
        int gateOpen = BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS;
        assertEquals(0, publish(start + gateOpen).sends());

        // Now something really does change. A gate that measured from the last *send* would be
        // wide open here, and the readout would be projected and sent on every tick from now on —
        // which is exactly the settled state the gate exists to bound.
        seat(201L, StationRoles.TACTICAL, new BlockCell(11, 1, 5));
        assertTrue(publish(start + gateOpen + 1).sent(HELM_ACTOR).isEmpty(),
                "a suppressed consideration must close the gate as firmly as a send does");
        assertTrue(publish(start + gateOpen + gateOpen).sent(HELM_ACTOR).isPresent(),
                "and it must open again one interval after that consideration");
    }

    @Test
    @DisplayName("a refused delivery is retried at the next interval, not on the next tick")
    void aRefusedDeliveryWaitsForTheGate() {
        seat(ENGINEERING_ACTOR, StationRoles.ENGINEERING, new BlockCell(5, 1, 5));
        RefusingSink refusing = new RefusingSink();
        long start = tickCounter;
        coordinator.publish(sources, frame(), new TickStamp(start), refusing);
        assertEquals(1, refusing.attempts());

        // A pair the transport refused holds no delivery. If that also meant it held no cadence
        // cursor, it would be projected and re-offered every tick for as long as the refusal
        // lasted — and a client that has not declared the channel refuses indefinitely.
        coordinator.publish(sources, frame(), new TickStamp(start + 1), refusing);
        assertEquals(1, refusing.attempts(), "the refusal must wait for the gate like anything else");
        assertEquals(0, coordinator.retainedPairs(), "and no client is holding anything");
        assertEquals(1, coordinator.trackedPairs(), "while the pair is still tracked");

        coordinator.publish(
                sources,
                frame(),
                new TickStamp(start + BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS),
                refusing);
        assertEquals(2, refusing.attempts(), "and is offered again once the gate opens");
        tickCounter = start + BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS + 1;
    }

    @Test
    @DisplayName("a pair that never landed and then loses entitlement is forgotten, not leaked")
    void anUndeliveredPairIsForgottenWhenItLosesEntitlement() {
        seat(ENGINEERING_ACTOR, StationRoles.ENGINEERING, new BlockCell(5, 1, 5));
        long start = tickCounter;
        coordinator.publish(sources, frame(), new TickStamp(start), new RefusingSink());
        assertEquals(1, coordinator.trackedPairs());

        protocol.disconnect(new ActorKey(ENGINEERING_ACTOR), tick());
        RecordingSink sink = publish(start + BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS);

        assertEquals(0, sink.clears(),
                "there is nothing on that client to erase, so no packet is spent saying so");
        assertEquals(0, coordinator.trackedPairs(), "and the cursor does not outlive the seat");
    }

    @Test
    @DisplayName("moving to a seat with fewer grants is not rate-limited")
    void aSeatChangeSkipsTheGate() {
        seat(HELM_ACTOR, StationRoles.HELM, new BlockCell(4, 1, 5));
        long start = tickCounter;
        assertTrue(publish(start).sent(HELM_ACTOR).orElseThrow().helm().present());

        // One tick later — well inside the gate — the pilot stands up and sits at Engineering.
        // Waiting out the interval would leave that client drawing Helm's actuator identities
        // under a seat the server no longer grants FLIGHT.
        moveSeat(HELM_ACTOR, StationRoles.ENGINEERING, new BlockCell(5, 1, 5));
        BridgeReadoutProjection after = publish(start + 1).sent(HELM_ACTOR).orElseThrow();

        assertFalse(after.helm().present(),
                "the narrowed scope must reach the client on the tick it narrowed");
        assertTrue(after.engineering().present(), "and the new seat's own detail with it");
    }

    @Test
    @DisplayName("a change below what a console draws is not a change")
    void subDisplayPrecisionChangesAreNotChanges() {
        BridgeReadoutProjection before = readoutMoving(12.500, 200L);
        // Four ten-thousandths of a metre per second, and four ticks of lease that do not cross a
        // whole second: both real in the simulation, neither visible on a console that shows
        // centimetres per second and whole seconds remaining.
        BridgeReadoutProjection after = readoutMoving(12.5004, 204L);

        assertTrue(BridgeReadoutCoordinator.sameDisplay(before, after),
                "a readout nobody could see change must not cost a packet");
    }

    @Test
    @DisplayName("a centimetre of velocity is a change, and so is a second of lease")
    void displayPrecisionChangesAreChanges() {
        BridgeReadoutProjection before = readoutMoving(12.500, 200L);

        assertFalse(BridgeReadoutCoordinator.sameDisplay(before, readoutMoving(12.52, 200L)),
                "two centimetres per second is a digit a pilot watches");
        assertFalse(BridgeReadoutCoordinator.sameDisplay(before, readoutMoving(12.500, 199L)),
                "and crossing a whole second of lease is a digit the holder watches");
    }

    @Test
    @DisplayName("ADR-0063 D13: a new bubble colour alone is a change a Tactical console draws")
    void aColourChangeAloneIsAChange() {
        assertTrue(BridgeReadoutCoordinator.sameDisplay(
                readoutWithColour(ShieldColour.BLUE), readoutWithColour(ShieldColour.BLUE)));
        assertFalse(BridgeReadoutCoordinator.sameDisplay(
                        readoutWithColour(ShieldColour.BLUE), readoutWithColour(ShieldColour.GREEN)),
                "the seat that changed the colour must see the new setting without waiting for another change");
    }

    /** The moving readout with Tactical's shield detail present, in one bubble colour. */
    private static BridgeReadoutProjection readoutWithColour(ShieldColour colour) {
        List<TacticalStationProjection.ShieldRegionRow> rows = new java.util.ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            rows.add(new TacticalStationProjection.ShieldRegionRow(
                    region, 1000, true, false, 1000, 250, 0, PowerFeed.IDLE, 0));
        }
        BridgeReadoutProjection base = readoutMoving(12.500, 200L);
        return new BridgeReadoutProjection(
                true, base.stateVersion(), base.alerts(), base.helm(), base.engineering(), base.crew(),
                base.omittedCrewCount(), base.control(), TacticalStationProjection.of(rows, colour),
                base.science(), base.damageControl());
    }

    /**
     * A readout carrying one moving hull and one held lease, at the two precisions the cadence
     * rule quantises.
     */
    private static BridgeReadoutProjection readoutMoving(double metresPerSecond, long leaseTicks) {
        KinematicsProjection kinematics = new KinematicsProjection(
                new TickStamp(50L),
                3L,
                new WorldPoint(0, 64, 0),
                Rotation.IDENTITY,
                new WorldVector(metresPerSecond, 0, 0),
                WorldVector.ZERO);
        HelmStationProjection helm = new HelmStationProjection(
                true,
                Optional.of(kinematics),
                ControlAuthorityProjection.omitted(),
                List.of());
        return new BridgeReadoutProjection(
                true,
                1L,
                new BridgeAlertProjection(true, AlertLevel.NOMINAL, List.of()),
                helm,
                EngineeringStationProjection.omitted(),
                List.of(),
                0,
                new ControlLeaseProjection(
                        true,
                        Optional.of(StationRoles.HELM),
                        Optional.of(ControlSharing.EXCLUSIVE),
                        true,
                        Optional.of("pilot"),
                        Optional.of(leaseTicks)),
                TacticalStationProjection.omitted(),
                ScienceStationProjection.omitted(),
                DamageControlStationProjection.omitted());
    }

    // ------------------------------------------------------------------ wiring

    private Map<ShipKey, List<BridgeReadoutCoordinator.Observer>> frame() {
        Map<ShipKey, List<BridgeReadoutCoordinator.Observer>> frame = new LinkedHashMap<>();
        frame.put(ship, BridgeReadoutEntitlements.observersOf(protocol, ship, actor -> true));
        return frame;
    }

    private RecordingSink publish() {
        return publish(tickCounter);
    }

    private RecordingSink publish(long tick) {
        tickCounter = Math.max(tickCounter, tick) + 1;
        RecordingSink sink = new RecordingSink();
        protocol.observe(active);
        coordinator.publish(sources, frame(), new TickStamp(tick), sink);
        return sink;
    }

    private void seat(long actor, StationRole role, BlockCell cell) {
        sessionsByActor.put(actor, nextSession++);
        open(actor, role, cell, 1L);
    }

    /**
     * Moves one actor to another station, the way the protocol does it: the same session id at a
     * higher incarnation, which closes the old seat in place.
     */
    private void moveSeat(long actor, StationRole role, BlockCell cell) {
        open(actor, role, cell, incarnationsByActor.merge(actor, 1L, Long::sum) + 1L);
    }

    private void open(long actor, StationRole role, BlockCell cell, long incarnation) {
        StationDescriptor descriptor =
                registry.bind(ship, role, cell, ControlSharing.EXCLUSIVE, tick());
        protocol.openSession(
                new SessionKey(sessionsByActor.get(actor), incarnation),
                new ActorKey(actor),
                active,
                descriptor.id(),
                StationAccessMode.PHYSICAL,
                tick()).orElseThrow();
    }

    private ComponentRecord registerShieldEmitter(BlockCell cell) {
        return components.register(
                ship,
                ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.FIXTURE,
                tick()).orElseThrow();
    }

    private ComponentRecord registerSensorArray(BlockCell cell, SensorMode mode) {
        return components.register(
                ship,
                SensorTypes.SEARCH_ARRAY,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new SensorExtension(SensorTypes.SEARCH_ARRAY, mode)),
                ComponentCause.FIXTURE,
                tick()).orElseThrow();
    }

    private static List<AlertSource> sourcesOf(BridgeReadoutProjection readout) {
        List<AlertSource> found = new ArrayList<>();
        for (BridgeAlert alert : readout.alerts().entries()) {
            found.add(alert.source());
        }
        return found;
    }

    private DecompressionShipView ventingView() {
        DecompressionSource source = new DecompressionSource(
                new ConnectionId(7L),
                ConnectionKind.BREACH,
                new ModelPoint(4.5, 0.5, 0.5),
                new CompartmentId(1L),
                Optional.empty(),
                true,
                1,
                90_000.0,
                1.0);
        return new DecompressionShipView(
                ship, new TickStamp(10L), 5L, 9L, DecompressionDegradeReason.NONE,
                List.of(source), List.of(), List.of(), List.of(), 0, false, false, false);
    }

    private static ShipProximityPort withinReach() {
        return query -> ShipResult.of(ProximityVerdict.WITHIN);
    }

    private void drainTopology() {
        for (int attempt = 0; attempt < 100; attempt++) {
            var view = topology.published(ship).orElse(null);
            if (view != null && !view.dirty() && !topology.dirty(ship)) {
                return;
            }
            topology.pumpTopology();
        }
        throw new AssertionError("topology did not converge");
    }

    private ShipHandle handle() {
        return new ShipHandle(ship, topology.scheduler().epoch(ship));
    }

    private TickStamp tick() {
        return new TickStamp(tickCounter++);
    }

    /** Records what the transport boundary was handed, which is what a client would receive. */
    private static final class RecordingSink implements BridgeReadoutCoordinator.Sink {

        private final Map<Long, BridgeReadoutProjection> sent = new LinkedHashMap<>();
        private int clears;

        @Override
        public boolean send(long observerId, ShipKey ship, BridgeReadoutProjection projection) {
            sent.put(observerId, projection);
            return true;
        }

        @Override
        public boolean clear(long observerId, ShipKey ship) {
            clears++;
            return true;
        }

        Optional<BridgeReadoutProjection> sent(long observerId) {
            return Optional.ofNullable(sent.get(observerId));
        }

        int sends() {
            return sent.size();
        }

        int clears() {
            return clears;
        }
    }

    /** A channel that cannot queue anything, which is what {@code canSend} answers mid-login. */
    private static final class RefusingSink implements BridgeReadoutCoordinator.Sink {

        private int attempts;

        @Override
        public boolean send(long observerId, ShipKey ship, BridgeReadoutProjection projection) {
            attempts++;
            return false;
        }

        @Override
        public boolean clear(long observerId, ShipKey ship) {
            return false;
        }

        int attempts() {
            return attempts;
        }
    }

    /**
     * A block port {@link RepairSystem} is constructed with but that nothing in this file ever
     * reports repair work through, so no method beyond the constructor call is ever reached.
     */
    private static final class NoOpRepairBlocks implements ShipBlockPort {

        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
            throw new UnsupportedOperationException("not exercised by this test");
        }

        @Override
        public long maxSampleRegionCells() {
            return 32L;
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
            throw new UnsupportedOperationException("not exercised by this test");
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
            throw new UnsupportedOperationException("not exercised by this test");
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not exercised by this test");
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not exercised by this test");
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
        }
    }

    /** An inventory port the minimal {@link RepairSystem} built here never actually reserves from. */
    private static final class NoOpRepairInventory implements RepairInventoryPort {

        @Override
        public Optional<RepairReservation> reserve(
                RepairActionKey action, RepairToolId tool, RepairMaterial material) {
            throw new UnsupportedOperationException("not exercised by this test");
        }

        @Override
        public void consume(RepairReservation reservation) {
            throw new UnsupportedOperationException("not exercised by this test");
        }

        @Override
        public void refund(RepairReservation reservation) {
            throw new UnsupportedOperationException("not exercised by this test");
        }
    }
}

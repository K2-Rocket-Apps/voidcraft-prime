package dev.voidcraft.domain.station;

import dev.voidcraft.domain.ship.NoForeignShips;
import static dev.voidcraft.domain.station.StationTestSupport.BRIDGE;
import static dev.voidcraft.domain.station.StationTestSupport.ENGINE_ROOM;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentCommands;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.domain.power.PowerAllocationCommands;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerCommands;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorCommands;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorTuning;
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
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Helm and Engineering really move through the shared station path.
 *
 * <p>Everything here is the production wiring: real Helm and power systems, real handlers, real
 * lease bridge. The suite exists to prove three things the pipeline tests cannot — that an
 * admitted command changes authoritative state, that losing the lease stops it changing, and that
 * an automation actor reaches exactly the same surface with no shortcut anywhere.
 */
class StationIntegrationTest {

    private static final ActorKey PILOT = new ActorKey(7);
    private static final ActorKey CHIEF = new ActorKey(8);
    private static final ActorKey CAPTAIN = new ActorKey(9);
    private static final ActorKey AUTOPILOT = new ActorKey(10);
    private static final ActorKey TACTICAL_OFFICER = new ActorKey(11);
    private static final ActorKey SCIENCE_OFFICER = new ActorKey(12);
    private static final SessionKey PILOT_SESSION = new SessionKey(100, 1);
    private static final SessionKey CHIEF_SESSION = new SessionKey(200, 1);
    private static final SessionKey CAPTAIN_SESSION = new SessionKey(300, 1);
    private static final SessionKey CAPTAIN_AT_HELM = new SessionKey(301, 1);
    private static final SessionKey AUTOPILOT_SESSION = new SessionKey(400, 1);
    private static final SessionKey TACTICAL_SESSION = new SessionKey(500, 1);
    private static final SessionKey SCIENCE_SESSION = new SessionKey(600, 1);
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final BlockCell TACTICAL_CELL = new BlockCell(2, 0, 0);
    private static final BlockCell SCIENCE_CELL = new BlockCell(3, 0, 0);

    private ComponentRegistry components;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private ReactorThermalSystem reactors;
    private HelmSystem helm;
    private ShieldSystem shieldBanks;
    private ShieldPowerSystem shieldPower;
    private StationRegistry stations;
    private StationProtocol protocol;
    private StationCommandBus bus;
    private StationTestSupport.MovableCrew crew;
    private StationDescriptor helmStation;
    private StationDescriptor engineering;
    private StationDescriptor captainChair;
    private StationDescriptor tacticalStation;
    private StationDescriptor scienceStation;
    private ShipKey ship;
    private long tick = 1L;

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
        PropulsionCommands propulsionCommands = new PropulsionCommands(propulsion, components);
        helm = new HelmSystem(propulsion, propulsionCommands);
        HelmCommands helmCommands = new HelmCommands(helm);

        crew = new StationTestSupport.MovableCrew();
        stations = new StationRegistry();
        protocol = new StationProtocol(
                stations,
                StationPolicy.standard().withRemoteRoles(Set.of(StationRoles.HELM)),
                StationPermissions.standard(),
                crew);
        protocol.addLeaseListener(new HelmLeaseBridge(helmCommands, StationRoles.HELM));

        PowerCommands powerCommands =
                new PowerCommands(topology, new StationSwitchAuthority(protocol));
        PowerAllocationCommands allocationCommands =
                new PowerAllocationCommands(allocation, new StationSwitchAuthority(protocol));
        ReactorCommands reactorCommands =
                new ReactorCommands(reactors, new StationSwitchAuthority(protocol));

        bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        bus.register(new HelmIntentHandler(helmCommands));
        bus.register(new PowerPriorityHandler(components, allocationCommands));
        bus.register(new PowerBreakerHandler(components, powerCommands));
        bus.register(new ReactorScramHandler(components, reactorCommands));
        bus.register(new ReactorShutdownHandler(components, reactorCommands));
        bus.register(new ReactorRestartHandler(components, reactorCommands));
        bus.register(new ReactorFlushCoolantHandler(components, reactorCommands));
        bus.register(new ReactorSetTargetHandler(components, reactorCommands));
        // Issue #21 registers the shield kinds. Issue #135 exercises SHIELD_SET_OVERCHARGE for
        // real from a Tactical seat below; allocation, frequency, and reinforcement still have no
        // submission in this suite, so their handlers exist only to satisfy start()'s "every
        // declared kind has a handler" invariant, exactly as the reactor kinds did for Issue #19.
        shieldBanks = new ShieldSystem(components);
        shieldPower = new ShieldPowerSystem(
                components, shieldBanks, allocation, topology,
                dev.voidcraft.model.shield.ShieldTuning.defaults(),
                dev.voidcraft.model.shield.ShieldFrequencyTuning.defaults(),
                Optional.empty(), Optional.empty());
        bus.register(new ShieldAllocationHandler(shieldPower));
        bus.register(new ShieldOverchargeHandler(stations, shieldPower));
        bus.register(new ShieldFrequencyHandler(shieldPower));
        bus.register(new ShieldReinforcementHandler(shieldPower));
        bus.register(new ShieldColourHandler(shieldPower));
        bus.register(new ShieldEnabledHandler(shieldPower));
        // This suite never submits a weapon fire command; the real handler exists only to satisfy
        // start()'s "every declared kind has a handler" invariant, exactly as the shield kinds do
        // above for Issue #21.
        StationTestSupport.SingleShipPorts weaponPorts = new StationTestSupport.SingleShipPorts(
                new ShipHandle(new ShipKey(999), ShipEpoch.INITIAL),
                new ShipFrame(
                        new DimensionKey("minecraft", "overworld"),
                        ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0));
        DamageEngine weaponDamage = new DamageEngine(
                weaponPorts, weaponPorts, weaponPorts, components, shieldBanks, shieldPower,
                new MaterialCatalog(),
                DamageConfig.defaults(DamageTier.S),
                ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()),
                new BoundedInvalidationQueue(64), Optional.empty());
        WeaponSystem weapons = new WeaponSystem(
                components, allocation, weaponDamage, weaponPorts, weaponPorts, NoForeignShips.INSTANCE,
                Optional.empty());
        bus.register(new WeaponFireHandler(components, weapons));
        bus.register(StationTestSupport.unexercised(
                StationCommandKinds.ATMOSPHERE_REQUEST_DOOR));
        // Issue #129 declares the airlock cycle and the manual override; this suite submits
        // neither, so these stand in only to satisfy start()'s "every declared kind has a
        // handler" invariant, exactly as the door kind above does.
        bus.register(StationTestSupport.unexercised(
                StationCommandKinds.ATMOSPHERE_REQUEST_AIRLOCK));
        bus.register(StationTestSupport.unexercised(
                StationCommandKinds.ATMOSPHERE_REQUEST_OVERRIDE));
        // Issue #35 registers both a sensor and a targeting kind with real handlers of their own.
        // Issue #135 exercises SENSOR_SET_MODE for real from a Science seat below; targeting,
        // EWAR, and release still have no submission in this suite, so their handlers stand in
        // only to satisfy start()'s "every declared kind has a handler" invariant, exactly as the
        // door handler above does.
        bus.register(new SensorModeHandler(components, new ComponentCommands(components)));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TARGETING_SELECT));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.EWAR_SET_MODE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TARGETING_RELEASE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.WEAPON_REQUEST_BANK_FIRE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.POINT_DEFENSE_SET_MODE_ALL));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRACTOR_SET_MODE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRACTOR_SET_STRENGTH));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRACTOR_SET_LENGTH));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRACTOR_SET_MODE_ALL));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.AUTOMATION_REQUEST_EDIT));
        // ADR-0148's four Defense kinds: this suite submits none.
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DEFENSE_SET_POLARIZATION));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DEFENSE_SET_POLARIZATION_POWER));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DEFENSE_SET_STEALTH));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_SELECT_TARGET));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_LOCK));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_ENERGIZE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_ABORT));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_SET_STANDBY));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.SHIELD_OPEN_TRANSPORT_WINDOW));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_SELECT_SITE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_RECALL_CREW));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_SCAN_SHIP));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_PATTERN_LOCK));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_INVOLUNTARY_ENERGIZE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_RELEASE_BRIG));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.COMMAND_AUTHORIZE_INVOLUNTARY));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_SET_INHIBITOR));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DEFENSE_SET_INHIBITOR));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DAMAGE_CONTROL_SET_INHIBITOR));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_REVOKE_COMMUNICATOR));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_REQUEST_WINDOW));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.SHIELD_ANSWER_TRANSPORT_WINDOW));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.SHIELD_SET_WINDOW_POLICY));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_SET_ENABLED));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_ACKNOWLEDGE_VACUUM));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_SELECT_DEPLOYMENT));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_SELECT_STATION));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_SELECT_BEACON));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRANSPORTER_EXTRACT_BEACON));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.WEAPON_REQUEST_BARRAGE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.NAV_PLANET_TRANSITION));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.WARP_HELM));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.WARP_ENGINEERING));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.WARP_COMMAND));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DRONE_SET_AUTO));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DRONE_SET_PRIORITY));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DRONE_SET_BEHAVIOR));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DRONE_LAUNCH));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DRONE_RECALL));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DRONE_RECALL_ALL));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.COMMAND_RECALL_DRONES));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DRONE_ASSIGN_TASK));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DRONE_PAUSE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DRONE_RESUME));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DRONE_FABRICATE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DRONE_CANCEL_FABRICATION));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.DRONE_SERVICE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.SENSOR_MARK_SUBSYSTEM));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.SENSOR_SET_FIRE_CONTROL_MODE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.SENSOR_SCAN_TARGET));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.SENSOR_SET_SCAN_FOCUS));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.POWER_RELEASE_LIFE_SUPPORT_LOCK));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRACTOR_SET_SWITCH));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRACTOR_SET_AUTO_LEVEL));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRACTOR_GROUP));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRACTOR_AUTO_CATCH));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.NAV_INTERCEPT));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.NAV_SET_ROUTE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.WEAPON_SET_ENGAGE_ALL));
        // This suite never submits a launcher or point-defense command either; both real handlers
        // exist only to satisfy start()'s "every declared kind has a handler" invariant now that
        // Issue #26 registers those two kinds too, exactly as the weapon handler above does for
        // WEAPON_REQUEST_FIRE.
        dev.voidcraft.domain.projectile.ProjectileRegistry projectiles =
                new dev.voidcraft.domain.projectile.ProjectileRegistry();
        dev.voidcraft.domain.launcher.LauncherSystem launchers =
                new dev.voidcraft.domain.launcher.LauncherSystem(
                        components, allocation, projectiles, weaponPorts);
        bus.register(new LauncherFireHandler(components, launchers));
        dev.voidcraft.domain.pointdefense.PointDefenseSystem pointDefense =
                new dev.voidcraft.domain.pointdefense.PointDefenseSystem(
                        components, allocation, projectiles, weaponPorts);
        bus.register(new PointDefenseModeHandler(components, pointDefense));
        bus.register(new ViewerRequestHandler(new dev.voidcraft.domain.viewscreen.ViewerSelectionBook()));
        // Issue #283 declares the Helm's throttle and two NAVIGATION kinds; this suite submits none,
        // so these stand in only to satisfy start()'s "every declared kind has a handler" invariant.
        bus.register(StationTestSupport.unexercised(StationCommandKinds.HELM_SET_THROTTLE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.HELM_SET_POWER_DISTRIBUTION));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.HELM_SET_VERTICAL_MODE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TARGETING_SET_TRACKS));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.COMMAND_CLAIM_CONSOLE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.NAV_SET_AUTOPILOT));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.NAV_SET_TARGET));
        // ADR-0119: tractor designations exist globally, but this suite does not exercise them.
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRACTOR_SELECT_TARGET));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRACTOR_RELEASE_TARGET));
        // #976 declares Engineering's emergency power mode; this suite submits none.
        bus.register(StationTestSupport.unexercised(StationCommandKinds.POWER_SET_EMERGENCY_MODE));
        // ADR-0187 declares the Helm's SLIPSTREAM; this suite submits none.
        bus.register(StationTestSupport.unexercised(StationCommandKinds.NAV_SLIPSTREAM));
        bus.start();

        ship = admit();
        protocol.observe(handle());
        helm.onLifecycleTransition(activation());
        reactors.onLifecycleTransition(activation());
        shieldBanks.onLifecycleTransition(activation());
        shieldPower.onLifecycleTransition(activation());
        helmStation = stations.bind(ship, StationRoles.HELM, BRIDGE, ControlSharing.EXCLUSIVE, stamp());
        engineering = stations.bind(
                ship, StationRoles.ENGINEERING, ENGINE_ROOM, ControlSharing.SHARED, stamp());
        captainChair = stations.bind(
                ship, StationRoles.CAPTAIN, new BlockCell(1, 0, 0), ControlSharing.EXCLUSIVE, stamp());
        tacticalStation = stations.bind(
                ship, StationRoles.TACTICAL, TACTICAL_CELL, ControlSharing.SHARED, stamp());
        scienceStation = stations.bind(
                ship, StationRoles.SCIENCE, SCIENCE_CELL, ControlSharing.SHARED, stamp());
        crew.place(PILOT, BRIDGE);
        crew.place(CAPTAIN, BRIDGE);
        crew.place(CHIEF, ENGINE_ROOM);
        crew.place(TACTICAL_OFFICER, TACTICAL_CELL);
        crew.place(SCIENCE_OFFICER, SCIENCE_CELL);
    }

    @Test
    @DisplayName("acquiring the helm lease is what grants flight control, and its id is the token")
    void leaseGrantsFlightControl() {
        seat(PILOT_SESSION, PILOT, helmStation, StationAccessMode.PHYSICAL);
        ControlLease lease = protocol.acquire(PILOT_SESSION, stamp()).orElseThrow();
        assertEquals(lease.id(), helm.tokenOf(ship).orElseThrow().id());
        assertEquals(PILOT, helm.tokenOf(ship).orElseThrow().holder());
    }

    @Test
    @DisplayName("an admitted helm command changes the authoritative intent")
    void helmCommandAppliesIntent() {
        seat(PILOT_SESSION, PILOT, helmStation, StationAccessMode.PHYSICAL);
        protocol.acquire(PILOT_SESSION, stamp());
        TickStamp now = stamp();
        assertEquals(
                CommandStatus.ACCEPTED, bus.submit(helmEnvelope(PILOT_SESSION, 1L), now).status());
        CommandAcknowledgement acknowledged = bus.drain(now).get(0);
        assertEquals(CommandStatus.APPLIED, acknowledged.status());
        assertEquals(stick(), helm.intentOf(ship));
    }

    @Test
    @DisplayName("without a lease the same command changes nothing")
    void withoutALeaseNothingMoves() {
        seat(PILOT_SESSION, PILOT, helmStation, StationAccessMode.PHYSICAL);
        TickStamp now = stamp();
        bus.submit(helmEnvelope(PILOT_SESSION, 1L), now);
        assertEquals(
                StationFaultCode.NO_CONTROL_LEASE, bus.drain(now).get(0).reason().orElseThrow());
        assertEquals(HelmIntent.IDLE, helm.intentOf(ship));
    }

    @Test
    @DisplayName("releasing the lease revokes flight control and later commands are refused")
    void releaseStopsFlight() {
        seat(PILOT_SESSION, PILOT, helmStation, StationAccessMode.PHYSICAL);
        protocol.acquire(PILOT_SESSION, stamp());
        protocol.release(PILOT_SESSION, stamp());
        assertTrue(helm.tokenOf(ship).isEmpty());
        TickStamp now = stamp();
        bus.submit(helmEnvelope(PILOT_SESSION, 1L), now);
        assertEquals(
                StationFaultCode.NO_CONTROL_LEASE, bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("a captain takeover moves flight control and the old holder is refused")
    void takeoverMovesControl() {
        seat(PILOT_SESSION, PILOT, helmStation, StationAccessMode.PHYSICAL);
        seat(CAPTAIN_SESSION, CAPTAIN, captainChair, StationAccessMode.PHYSICAL);
        seat(CAPTAIN_AT_HELM, CAPTAIN, helmStation, StationAccessMode.PHYSICAL);
        ControlLease pilots = protocol.acquire(PILOT_SESSION, stamp()).orElseThrow();
        ControlLease taken = protocol.takeOver(CAPTAIN_AT_HELM, stamp()).orElseThrow();
        assertNotEquals(pilots.id(), taken.id());
        assertEquals(taken.id(), helm.tokenOf(ship).orElseThrow().id());
        assertEquals(CAPTAIN, helm.tokenOf(ship).orElseThrow().holder());

        TickStamp now = stamp();
        bus.submit(helmEnvelope(PILOT_SESSION, 1L), now);
        bus.submit(helmEnvelope(CAPTAIN_AT_HELM, 1L), now);
        List<CommandAcknowledgement> acknowledged = bus.drain(now);
        assertEquals(
                StationFaultCode.NO_CONTROL_LEASE,
                acknowledged.stream()
                        .filter(ack -> ack.session().equals(PILOT_SESSION))
                        .findFirst().orElseThrow().reason().orElseThrow());
        assertEquals(
                CommandStatus.APPLIED,
                acknowledged.stream()
                        .filter(ack -> ack.session().equals(CAPTAIN_AT_HELM))
                        .findFirst().orElseThrow().status());
    }

    @Test
    @DisplayName("an engineering priority command really sheds the lower band")
    void engineeringPriorityApplies() {
        register(PowerTypes.GENERATOR, cell(0), 10, 16);
        ComponentRecord high = register(PowerTypes.CONSUMER, cell(1), 8, 16);
        ComponentRecord low = register(PowerTypes.CONSUMER, cell(2), 8, 16);
        drainTopology();
        seat(CHIEF_SESSION, CHIEF, engineering, StationAccessMode.PHYSICAL);
        protocol.acquire(CHIEF_SESSION, stamp());

        TickStamp now = stamp();
        bus.submit(priorityEnvelope(CHIEF_SESSION, 1L, high.key(), PowerPriority.HIGH), now);
        bus.submit(priorityEnvelope(CHIEF_SESSION, 2L, low.key(), PowerPriority.LOW), now);
        List<CommandAcknowledgement> acknowledged = bus.drain(now);
        assertTrue(acknowledged.stream().allMatch(CommandAcknowledgement::applied));

        PowerAllocationView view = allocation.solve(handle(), stamp()).orElseThrow();
        assertEquals(8, view.consumers().get(PowerNodeId.ofComponent(high.key())).served());
        assertEquals(2, view.consumers().get(PowerNodeId.ofComponent(low.key())).served());
        assertEquals(
                PowerShedReason.PRIORITY,
                view.consumers().get(PowerNodeId.ofComponent(low.key())).reason());
    }

    @Test
    @DisplayName("a breaker action really opens the breaker; a non-breaker target is unavailable")
    void breakerActionApplies() {
        register(PowerTypes.GENERATOR, cell(0), 10, 16);
        ComponentRecord breaker = register(PowerTypes.BREAKER, cell(1), 0, 16);
        ComponentRecord consumer = register(PowerTypes.CONSUMER, cell(2), 8, 16);
        drainTopology();
        seat(CHIEF_SESSION, CHIEF, engineering, StationAccessMode.PHYSICAL);
        protocol.acquire(CHIEF_SESSION, stamp());

        TickStamp now = stamp();
        bus.submit(breakerEnvelope(CHIEF_SESSION, 1L, breaker.key(), false), now);
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());
        PowerLinkExtension after = (PowerLinkExtension)
                components.get(breaker.key(), ship).orElseThrow().extension().orElseThrow();
        assertEquals(false, after.closed());

        TickStamp later = stamp();
        bus.submit(breakerEnvelope(CHIEF_SESSION, 2L, consumer.key(), false), later);
        assertEquals(
                StationFaultCode.TARGET_UNAVAILABLE,
                bus.drain(later).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("an automation actor uses the same surface with no privileged entry point")
    void automationUsesTheSameSurface() {
        // No locator entry: the autopilot is not standing anywhere. It reaches the station through
        // the remote context the server policy authorised, and is then held to every other stage
        // exactly as a player is.
        seat(AUTOPILOT_SESSION, AUTOPILOT, helmStation, StationAccessMode.REMOTE);

        TickStamp beforeLease = stamp();
        bus.submit(helmEnvelope(AUTOPILOT_SESSION, 1L), beforeLease);
        assertEquals(
                StationFaultCode.NO_CONTROL_LEASE,
                bus.drain(beforeLease).get(0).reason().orElseThrow());
        assertEquals(HelmIntent.IDLE, helm.intentOf(ship));

        ControlLease lease = protocol.acquire(AUTOPILOT_SESSION, stamp()).orElseThrow();
        assertEquals(lease.id(), helm.tokenOf(ship).orElseThrow().id());
        TickStamp now = stamp();
        bus.submit(helmEnvelope(AUTOPILOT_SESSION, 2L), now);
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());
        assertEquals(stick(), helm.intentOf(ship));
    }

    @Test
    @DisplayName("an automation actor is refused the domain its seat does not grant")
    void automationHasNoExtraPermission() {
        seat(AUTOPILOT_SESSION, AUTOPILOT, helmStation, StationAccessMode.REMOTE);
        protocol.acquire(AUTOPILOT_SESSION, stamp());
        ComponentRecord consumer = register(PowerTypes.CONSUMER, cell(1), 8, 16);
        drainTopology();
        TickStamp now = stamp();
        bus.submit(
                new CommandEnvelope(
                        AUTOPILOT_SESSION, 1L, StationCommandKinds.POWER_SET_PRIORITY, handle(),
                        helmStation.id(), new CommandTarget.OnComponent(consumer.key()),
                        new CommandPayload.PowerPriorityPayload(PowerPriority.CRITICAL)),
                now);
        assertEquals(
                StationFaultCode.NO_PERMISSION, bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("an engineering scram command really scrams the reactor through the station path")
    void reactorScramApplies() {
        ComponentRecord reactor = register(PowerTypes.GENERATOR, cell(0), 64, 16);
        drainTopology();
        seat(CHIEF_SESSION, CHIEF, engineering, StationAccessMode.PHYSICAL);
        protocol.acquire(CHIEF_SESSION, stamp());

        TickStamp now = stamp();
        bus.submit(reactorScramEnvelope(CHIEF_SESSION, 1L, reactor.key()), now);
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());

        tickReactor();
        assertEquals(
                ReactorMode.SCRAMMED,
                reactors.last(ship).orElseThrow().reactors()
                        .get(PowerNodeId.ofComponent(reactor.key())).state().mode());
    }

    @Test
    @DisplayName("an engineering set-target command really commands a new ramp target")
    void reactorSetTargetApplies() {
        ComponentRecord reactor = register(PowerTypes.GENERATOR, cell(0), 64, 16);
        drainTopology();
        seat(CHIEF_SESSION, CHIEF, engineering, StationAccessMode.PHYSICAL);
        protocol.acquire(CHIEF_SESSION, stamp());

        TickStamp now = stamp();
        bus.submit(reactorSetTargetEnvelope(CHIEF_SESSION, 1L, reactor.key(), 32), now);
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());

        tickReactor();
        assertEquals(
                32,
                reactors.last(ship).orElseThrow().reactors()
                        .get(PowerNodeId.ofComponent(reactor.key())).state().targetWatts());
    }

    @Test
    @DisplayName("a helm-seated actor is refused an engineering reactor command by domain, not by station")
    void helmCannotInvokeEngineeringReactorCommands() {
        ComponentRecord reactor = register(PowerTypes.GENERATOR, cell(0), 64, 16);
        drainTopology();
        seat(PILOT_SESSION, PILOT, helmStation, StationAccessMode.PHYSICAL);
        protocol.acquire(PILOT_SESSION, stamp());

        TickStamp now = stamp();
        bus.submit(
                new CommandEnvelope(
                        PILOT_SESSION, 1L, StationCommandKinds.REACTOR_SCRAM, handle(),
                        helmStation.id(), new CommandTarget.OnComponent(reactor.key()),
                        new CommandPayload.ReactorScramPayload()),
                now);
        assertEquals(
                StationFaultCode.NO_PERMISSION, bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("a Tactical-seated actor really commands a shield region's overcharge ceiling")
    void tacticalShieldOverchargeApplies() {
        ComponentRecord emitter = registerShieldEmitter(cell(6));
        long revision = shieldBanks.snapshot(ship).orElseThrow().revision();
        shieldBanks.setEmitters(ship, revision, ShieldRegion.FORWARD, List.of(emitter.key()))
                .orElseThrow();
        seat(TACTICAL_SESSION, TACTICAL_OFFICER, tacticalStation, StationAccessMode.PHYSICAL);
        protocol.acquire(TACTICAL_SESSION, stamp());

        TickStamp now = stamp();
        bus.submit(
                shieldOverchargeEnvelope(TACTICAL_SESSION, 1L, tacticalStation,
                        ShieldRegion.FORWARD, 1300),
                now);
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());

        assertEquals(
                1300,
                shieldBanks.snapshot(ship).orElseThrow()
                        .region(ShieldRegion.FORWARD).overchargeTargetPermille(),
                "the shield system's own committed state must really have changed");
    }

    @Test
    @DisplayName(
            "an Engineering-seated actor really commands a shield region's allocation priority "
                    + "(shield.set_allocation is POWER-domain, ADR-0047 D3, not Tactical's)")
    void engineeringShieldAllocationApplies() {
        ComponentRecord emitter = registerShieldEmitter(cell(9));
        long revision = shieldBanks.snapshot(ship).orElseThrow().revision();
        shieldBanks.setEmitters(ship, revision, ShieldRegion.AFT, List.of(emitter.key()))
                .orElseThrow();
        seat(CHIEF_SESSION, CHIEF, engineering, StationAccessMode.PHYSICAL);
        protocol.acquire(CHIEF_SESSION, stamp());

        TickStamp now = stamp();
        bus.submit(
                shieldAllocationEnvelope(CHIEF_SESSION, 1L, engineering, ShieldRegion.AFT, PowerPriority.HIGH),
                now);
        // ShieldAllocationHandler ranks every emitter of the region in the general power
        // allocator (PowerAllocationSystem.setPriority), which exposes no direct per-consumer
        // read — only the effect of a later solve() under real contention does, and that
        // contention-resolution behaviour already has its own domain-level coverage
        // (ShieldAllocationHandler/ShieldStationHandlersTest). What this test proves is that the
        // command reaches that handler through the real pipeline from an Engineering seat at all,
        // which an emitterless region would refuse as QUADRANT_UNAVAILABLE rather than APPLIED —
        // so APPLIED here already means the handler ran the whole way through.
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());
    }

    @Test
    @DisplayName("a Tactical-seated actor is refused an Engineering shield allocation command by domain")
    void tacticalCannotInvokeEngineeringShieldAllocation() {
        ComponentRecord emitter = registerShieldEmitter(cell(10));
        long revision = shieldBanks.snapshot(ship).orElseThrow().revision();
        shieldBanks.setEmitters(ship, revision, ShieldRegion.PORT, List.of(emitter.key()))
                .orElseThrow();
        seat(TACTICAL_SESSION, TACTICAL_OFFICER, tacticalStation, StationAccessMode.PHYSICAL);
        protocol.acquire(TACTICAL_SESSION, stamp());

        TickStamp now = stamp();
        bus.submit(
                shieldAllocationEnvelope(
                        TACTICAL_SESSION, 1L, tacticalStation, ShieldRegion.PORT, PowerPriority.HIGH),
                now);
        assertEquals(
                StationFaultCode.NO_PERMISSION, bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("a Science-seated actor really commands a registered sensor array's mode")
    void scienceSensorModeApplies() {
        ComponentRecord array = registerSensorArray(cell(7), SensorMode.PASSIVE);
        seat(SCIENCE_SESSION, SCIENCE_OFFICER, scienceStation, StationAccessMode.PHYSICAL);
        protocol.acquire(SCIENCE_SESSION, stamp());

        TickStamp now = stamp();
        bus.submit(
                sensorModeEnvelope(SCIENCE_SESSION, 1L, scienceStation, array.key(),
                        SensorMode.ACTIVE),
                now);
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());

        SensorExtension extension = (SensorExtension) components.get(array.key(), ship)
                .orElseThrow().extension().orElseThrow();
        assertEquals(SensorMode.ACTIVE, extension.mode(), "the array's own mode must have changed");
    }

    @Test
    @DisplayName("a Science-seated actor is refused Tactical's SHIELDS domain by permission, not station")
    void scienceCannotInvokeTacticalShieldCommands() {
        seat(SCIENCE_SESSION, SCIENCE_OFFICER, scienceStation, StationAccessMode.PHYSICAL);
        protocol.acquire(SCIENCE_SESSION, stamp());

        TickStamp now = stamp();
        bus.submit(
                shieldOverchargeEnvelope(SCIENCE_SESSION, 1L, scienceStation,
                        ShieldRegion.FORWARD, 1300),
                now);
        assertEquals(
                StationFaultCode.NO_PERMISSION, bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("a Tactical-seated actor is refused Science's SENSORS domain by permission, not station")
    void tacticalCannotInvokeScienceSensorCommands() {
        ComponentRecord array = registerSensorArray(cell(8), SensorMode.PASSIVE);
        seat(TACTICAL_SESSION, TACTICAL_OFFICER, tacticalStation, StationAccessMode.PHYSICAL);
        protocol.acquire(TACTICAL_SESSION, stamp());

        TickStamp now = stamp();
        bus.submit(
                sensorModeEnvelope(TACTICAL_SESSION, 1L, tacticalStation, array.key(),
                        SensorMode.ACTIVE),
                now);
        assertEquals(
                StationFaultCode.NO_PERMISSION, bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("the migrated switch authority answers from crew state, not a placeholder")
    void switchAuthorityFollowsTheLease() {
        StationSwitchAuthority authority = new StationSwitchAuthority(protocol);
        seat(CHIEF_SESSION, CHIEF, engineering, StationAccessMode.PHYSICAL);
        assertEquals(false, authority.maySwitch(CHIEF, ship));
        protocol.acquire(CHIEF_SESSION, stamp());
        assertTrue(authority.maySwitch(CHIEF, ship));
        assertEquals(false, authority.maySwitch(PILOT, ship));
        protocol.release(CHIEF_SESSION, stamp());
        assertEquals(false, authority.maySwitch(CHIEF, ship));
    }

    private void seat(
            SessionKey key, ActorKey actor, StationDescriptor station, StationAccessMode access) {
        protocol.openSession(key, actor, handle(), station.id(), access, stamp()).orElseThrow();
    }

    private CommandEnvelope helmEnvelope(SessionKey session, long sequence) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.HELM_SET_INTENT, handle(),
                helmStation.id(), CommandTarget.NONE, new CommandPayload.HelmIntentPayload(stick()));
    }

    private CommandEnvelope priorityEnvelope(
            SessionKey session, long sequence, dev.voidcraft.model.component.ComponentKey consumer,
            PowerPriority priority) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.POWER_SET_PRIORITY, handle(),
                engineering.id(), new CommandTarget.OnComponent(consumer),
                new CommandPayload.PowerPriorityPayload(priority));
    }

    private CommandEnvelope breakerEnvelope(
            SessionKey session, long sequence, dev.voidcraft.model.component.ComponentKey breaker,
            boolean closed) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.POWER_REQUEST_BREAKER, handle(),
                engineering.id(), new CommandTarget.OnComponent(breaker),
                new CommandPayload.BreakerPayload(closed));
    }

    private CommandEnvelope reactorScramEnvelope(
            SessionKey session, long sequence, dev.voidcraft.model.component.ComponentKey reactor) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.REACTOR_SCRAM, handle(),
                engineering.id(), new CommandTarget.OnComponent(reactor),
                new CommandPayload.ReactorScramPayload());
    }

    private CommandEnvelope reactorSetTargetEnvelope(
            SessionKey session, long sequence, dev.voidcraft.model.component.ComponentKey reactor,
            int targetWatts) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.REACTOR_SET_TARGET, handle(),
                engineering.id(), new CommandTarget.OnComponent(reactor),
                new CommandPayload.ReactorSetTargetPayload(targetWatts));
    }

    private CommandEnvelope shieldOverchargeEnvelope(
            SessionKey session, long sequence, StationDescriptor submittingStation,
            ShieldRegion region, int targetPermille) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.SHIELD_SET_OVERCHARGE, handle(),
                submittingStation.id(), new CommandTarget.OnRegion(region),
                new CommandPayload.ShieldOverchargePayload(targetPermille));
    }

    private CommandEnvelope shieldAllocationEnvelope(
            SessionKey session, long sequence, StationDescriptor submittingStation,
            ShieldRegion region, PowerPriority priority) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.SHIELD_SET_ALLOCATION, handle(),
                submittingStation.id(), new CommandTarget.OnRegion(region),
                new CommandPayload.ShieldAllocationPayload(priority));
    }

    private CommandEnvelope sensorModeEnvelope(
            SessionKey session, long sequence, StationDescriptor submittingStation,
            dev.voidcraft.model.component.ComponentKey array, SensorMode mode) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.SENSOR_SET_MODE, handle(),
                submittingStation.id(), new CommandTarget.OnComponent(array),
                new CommandPayload.SensorModePayload(mode));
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
                stamp()).orElseThrow();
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
                stamp()).orElseThrow();
    }

    private void tickReactor() {
        topology.pumpTopology();
        TickStamp now = stamp();
        allocation.solve(handle(), now);
        reactors.step(handle(), now);
        reactors.commitQueued(handle(), now);
    }

    private static HelmIntent stick() {
        return new HelmIntent(
                new ModelVector(0, 0, 1), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.NONE, false);
    }

    private ShipKey admit() {
        ShipKey key = new ShipKey(1);
        ShipHandle untracked = new ShipHandle(key, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(key, untracked.epoch().next());
        ShipHandle active = new ShipHandle(key, discovered.epoch().next());
        ShipLifecycleTransition appear = new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp());
        ShipLifecycleTransition activate = new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp());
        topology.onLifecycleTransition(appear);
        topology.onLifecycleTransition(activate);
        allocation.onLifecycleTransition(appear);
        allocation.onLifecycleTransition(activate);
        reactors.onLifecycleTransition(appear);
        return key;
    }

    private ShipLifecycleTransition activation() {
        ShipHandle discovered = new ShipHandle(ship, ShipEpoch.INITIAL.next());
        return new ShipLifecycleTransition(
                discovered, handle(), ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp());
    }

    private ComponentRecord register(ComponentTypeId type, BlockCell cell, int declared, int link) {
        return components.register(
                ship,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, link, true)),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private void drainTopology() {
        for (int attempt = 0; attempt < 1_000; attempt++) {
            var view = topology.published(ship).orElse(null);
            if (view != null && !view.dirty() && !topology.dirty(ship)) {
                return;
            }
            topology.pumpTopology();
        }
        throw new AssertionError("published view did not converge for " + ship);
    }

    private ShipHandle handle() {
        return new ShipHandle(ship, topology.scheduler().epoch(ship));
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 0, 0);
    }
}

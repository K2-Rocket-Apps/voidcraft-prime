package dev.voidcraft.domain.station;

import dev.voidcraft.domain.ship.NoForeignShips;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldCommandOrigin;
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
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldFaultCode;
import dev.voidcraft.model.shield.ShieldFrequencyMath;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldTuning;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #21's Tactical and Engineering shield commands really move through the shared station
 * path: role, lease, rate, resource, and current-state validation, with two-client contention.
 */
class ShieldStationHandlersTest {

    private static final ActorKey GUNNER = new ActorKey(21);
    private static final ActorKey CHIEF = new ActorKey(22);
    private static final ActorKey SCIENTIST = new ActorKey(23);
    private static final SessionKey GUNNER_SESSION = new SessionKey(500, 1);
    private static final SessionKey CHIEF_SESSION = new SessionKey(600, 1);
    private static final SessionKey CHIEF_TACTICAL_SESSION = new SessionKey(650, 1);
    private static final SessionKey SCIENCE_SESSION = new SessionKey(700, 1);
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final BlockCell TACTICAL_CELL = new BlockCell(0, 0, 0);
    private static final BlockCell ENGINEERING_CELL = new BlockCell(0, 0, 20);
    private static final BlockCell SCIENCE_CELL = new BlockCell(0, 0, 40);

    private ComponentRegistry components;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private ShieldSystem shields;
    private ShieldPowerSystem shieldPower;
    private StationRegistry stations;
    private StationProtocol protocol;
    private StationCommandBus bus;
    private StationTestSupport.MovableCrew crew;
    private StationDescriptor tactical;
    private StationDescriptor engineering;
    private StationDescriptor science;
    private ShipKey ship;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        components = new ComponentRegistry(catalog);
        topology = new PowerNetworkSystem(
                components,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(components, topology);
        shields = new ShieldSystem(components);
        shieldPower = new ShieldPowerSystem(
                components, shields, allocation, topology,
                ShieldPowerSystemTuning.test(), ShieldPowerSystemTuning.testFrequency(),
                Optional.empty(), Optional.empty());
        components.addListener(topology);
        components.addListener(allocation);

        crew = new StationTestSupport.MovableCrew();
        stations = new StationRegistry();
        protocol = new StationProtocol(
                stations, StationPolicy.standard(), StationPermissions.standard(), crew);
        bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        bus.register(new HelmIntentHandler(new dev.voidcraft.domain.helm.HelmCommands(
                new dev.voidcraft.domain.helm.HelmSystem(
                        new dev.voidcraft.domain.propulsion.PropulsionSystem(components),
                        new dev.voidcraft.domain.propulsion.PropulsionCommands(
                                new dev.voidcraft.domain.propulsion.PropulsionSystem(components),
                                components)))));
        bus.register(new PowerPriorityHandler(components,
                new dev.voidcraft.domain.power.PowerAllocationCommands(
                        allocation, new StationSwitchAuthority(protocol))));
        bus.register(new PowerBreakerHandler(components,
                new dev.voidcraft.domain.power.PowerCommands(
                        topology, new StationSwitchAuthority(protocol))));
        dev.voidcraft.domain.power.ReactorThermalSystem reactors =
                new dev.voidcraft.domain.power.ReactorThermalSystem(
                        components, topology, allocation,
                        dev.voidcraft.model.power.ReactorTuning.defaults(), Optional.empty());
        dev.voidcraft.domain.power.ReactorCommands reactorCommands =
                new dev.voidcraft.domain.power.ReactorCommands(
                        reactors, new StationSwitchAuthority(protocol));
        bus.register(new ReactorScramHandler(components, reactorCommands));
        bus.register(new ReactorShutdownHandler(components, reactorCommands));
        bus.register(new ReactorRestartHandler(components, reactorCommands));
        bus.register(new ReactorFlushCoolantHandler(components, reactorCommands));
        bus.register(new ReactorSetTargetHandler(components, reactorCommands));
        bus.register(new ShieldAllocationHandler(shieldPower));
        bus.register(new ShieldOverchargeHandler(stations, shieldPower));
        bus.register(new ShieldFrequencyHandler(shieldPower));
        bus.register(new ShieldReinforcementHandler(shieldPower));
        bus.register(new ShieldColourHandler(shieldPower));
        bus.register(new ShieldEnabledHandler(shieldPower));
        // This suite never submits a weapon fire command; the real handler exists only to satisfy
        // start()'s "every declared kind has a handler" invariant now that Issue #25 registers
        // WEAPON_REQUEST_FIRE too, exactly as the shield kinds did for reactor-only suites.
        StationTestSupport.SingleShipPorts weaponPorts = new StationTestSupport.SingleShipPorts(
                new ShipHandle(new ShipKey(999), ShipEpoch.INITIAL),
                new ShipFrame(
                        new DimensionKey("minecraft", "overworld"),
                        ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0));
        DamageEngine weaponDamage = new DamageEngine(
                weaponPorts, weaponPorts, weaponPorts, components, shields, shieldPower,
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
        // Nor a sensor or targeting command. Issue #35 registers both kinds with real handlers of
        // their own; these stand in only to satisfy start()'s "every declared kind has a handler"
        // invariant, exactly as the door handler above does.
        bus.register(StationTestSupport.unexercised(StationCommandKinds.SENSOR_SET_MODE));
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
        tactical = stations.bind(
                ship, StationRoles.TACTICAL, TACTICAL_CELL, ControlSharing.EXCLUSIVE, stamp());
        engineering = stations.bind(
                ship, StationRoles.ENGINEERING, ENGINEERING_CELL, ControlSharing.SHARED, stamp());
        science = stations.bind(
                ship, StationRoles.SCIENCE, SCIENCE_CELL, ControlSharing.SHARED, stamp());
        crew.place(GUNNER, TACTICAL_CELL);
        crew.place(CHIEF, ENGINEERING_CELL);
        crew.place(SCIENTIST, SCIENCE_CELL);

        register(PowerTypes.GENERATOR, new BlockCell(2, 0, 0), 64);
        ComponentRecord emitter = registerEmitter(new BlockCell(3, 0, 0));
        long revision = shields.snapshot(ship).orElseThrow().revision();
        shields.setEmitters(ship, revision, ShieldRegion.FORWARD, List.of(emitter.key()))
                .orElseThrow();
        drainTopology();
        tickShields();
    }

    @Test
    @DisplayName("a seated tactical lease holder's overcharge command changes the bank")
    void tacticalOverchargeApplies() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        assertEquals(CommandStatus.ACCEPTED,
                bus.submit(overchargeEnvelope(GUNNER_SESSION, 1L, tactical, 1500), now).status());
        CommandAcknowledgement acknowledged = bus.drain(now).get(0);
        assertEquals(CommandStatus.APPLIED, acknowledged.status());
        assertEquals(1500, shields.snapshot(ship).orElseThrow()
                .region(ShieldRegion.FORWARD).overchargeTargetPermille());
    }

    @Test
    @DisplayName("a science-seated actor is refused a shields command by domain")
    void scienceCannotCommandShields() {
        seat(SCIENCE_SESSION, SCIENTIST, science);
        protocol.acquire(SCIENCE_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(overchargeEnvelope(SCIENCE_SESSION, 1L, science, 1500), now);
        assertEquals(StationFaultCode.NO_PERMISSION,
                bus.drain(now).get(0).reason().orElseThrow());
        assertEquals(1000, shields.snapshot(ship).orElseThrow()
                .region(ShieldRegion.FORWARD).overchargeTargetPermille());
    }

    @Test
    @DisplayName("without a lease the same tactical command changes nothing")
    void withoutLeaseNothingChanges() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        TickStamp now = stamp();
        bus.submit(overchargeEnvelope(GUNNER_SESSION, 1L, tactical, 1500), now);
        assertEquals(StationFaultCode.NO_CONTROL_LEASE,
                bus.drain(now).get(0).reason().orElseThrow());
        assertEquals(1000, shields.snapshot(ship).orElseThrow()
                .region(ShieldRegion.FORWARD).overchargeTargetPermille());
    }

    @Test
    @DisplayName("an overcharge past the configured maximum is refused as a resource limit")
    void overchargePastLimitIsRefused() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(overchargeEnvelope(GUNNER_SESSION, 1L, tactical, 1501), now);
        assertEquals(StationFaultCode.INSUFFICIENT_RESOURCE,
                bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("an overcharge on an emitterless quadrant is refused by current state")
    void overchargeOnDeadQuadrantIsRefused() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(new CommandEnvelope(
                GUNNER_SESSION, 1L, StationCommandKinds.SHIELD_SET_OVERCHARGE, handle(),
                tactical.id(), new CommandTarget.OnRegion(ShieldRegion.AFT),
                new CommandPayload.ShieldOverchargePayload(1500)), now);
        assertEquals(StationFaultCode.COMPONENT_UNAVAILABLE,
                bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("engineering's allocation command ranks the region's emitters")
    void engineeringAllocationApplies() {
        seat(CHIEF_SESSION, CHIEF, engineering);
        protocol.acquire(CHIEF_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(new CommandEnvelope(
                CHIEF_SESSION, 1L, StationCommandKinds.SHIELD_SET_ALLOCATION, handle(),
                engineering.id(), new CommandTarget.OnRegion(ShieldRegion.FORWARD),
                new CommandPayload.ShieldAllocationPayload(PowerPriority.CRITICAL)), now);
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());
    }

    @Test
    @DisplayName("two same-tick overcharge desired states coalesce per region")
    void overchargeCoalescesPerRegion() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(overchargeEnvelope(GUNNER_SESSION, 1L, tactical, 1200), now);
        bus.submit(overchargeEnvelope(GUNNER_SESSION, 2L, tactical, 1500), now);
        List<CommandAcknowledgement> acknowledged = bus.drain(now);
        assertTrue(acknowledged.stream()
                .anyMatch(ack -> ack.status() == CommandStatus.SUPERSEDED));
        assertEquals(1500, shields.snapshot(ship).orElseThrow()
                .region(ShieldRegion.FORWARD).overchargeTargetPermille(),
                "the newer desired state wins");
    }

    @Test
    @DisplayName("a seated tactical lease holder's frequency command changes the bank")
    void tacticalFrequencyApplies() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        assertEquals(CommandStatus.ACCEPTED,
                bus.submit(frequencyEnvelope(GUNNER_SESSION, 1L, tactical, 800), now).status());
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());
        assertEquals(800, shields.snapshot(ship).orElseThrow()
                .region(ShieldRegion.FORWARD).targetFrequencyDeciGhz());
    }

    @Test
    @DisplayName("a science-seated actor is refused a frequency command by domain")
    void scienceCannotCommandFrequency() {
        seat(SCIENCE_SESSION, SCIENTIST, science);
        protocol.acquire(SCIENCE_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(frequencyEnvelope(SCIENCE_SESSION, 1L, science, 800), now);
        assertEquals(StationFaultCode.NO_PERMISSION,
                bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("without a lease the same frequency command changes nothing")
    void frequencyWithoutLeaseChangesNothing() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        TickStamp now = stamp();
        bus.submit(frequencyEnvelope(GUNNER_SESSION, 1L, tactical, 800), now);
        assertEquals(StationFaultCode.NO_CONTROL_LEASE,
                bus.drain(now).get(0).reason().orElseThrow());
        assertEquals(ShieldFrequencyMath.toDeciGhz(ShieldRegionState.DEFAULT_FREQUENCY_GHZ),
                shields.snapshot(ship).orElseThrow().region(ShieldRegion.FORWARD).targetFrequencyDeciGhz());
    }

    @Test
    @DisplayName("two same-tick frequency desired states coalesce per region")
    void frequencyCoalescesPerRegion() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(frequencyEnvelope(GUNNER_SESSION, 1L, tactical, 200), now);
        bus.submit(frequencyEnvelope(GUNNER_SESSION, 2L, tactical, 900), now);
        List<CommandAcknowledgement> acknowledged = bus.drain(now);
        assertTrue(acknowledged.stream()
                .anyMatch(ack -> ack.status() == CommandStatus.SUPERSEDED));
        assertEquals(900, shields.snapshot(ship).orElseThrow()
                .region(ShieldRegion.FORWARD).targetFrequencyDeciGhz(),
                "the newer desired state wins");
    }

    @Test
    @DisplayName("a seated tactical lease holder's reinforcement command changes the bank")
    void tacticalReinforcementApplies() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        assertEquals(CommandStatus.ACCEPTED,
                bus.submit(reinforcementEnvelope(GUNNER_SESSION, 1L, tactical, 400), now).status());
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());
        assertEquals(400, shields.snapshot(ship).orElseThrow()
                .region(ShieldRegion.FORWARD).reinforcementPermille());
    }

    @Test
    @DisplayName("reinforcement above the tuned maximum is refused as a resource limit")
    void reinforcementPastLimitIsRefused() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        // The test tuning's maximum is 800; 900 is still inside the payload's structural 0..1000
        // shape but past the server's configured ceiling.
        bus.submit(reinforcementEnvelope(GUNNER_SESSION, 1L, tactical, 900), now);
        assertEquals(StationFaultCode.INSUFFICIENT_RESOURCE,
                bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("reinforcement on an emitterless quadrant is refused by current state")
    void reinforcementOnDeadQuadrantIsRefused() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(new CommandEnvelope(
                GUNNER_SESSION, 1L, StationCommandKinds.SHIELD_SET_REINFORCEMENT, handle(),
                tactical.id(), new CommandTarget.OnRegion(ShieldRegion.AFT),
                new CommandPayload.ShieldReinforcementPayload(400)), now);
        assertEquals(StationFaultCode.COMPONENT_UNAVAILABLE,
                bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("standing reinforcement down to zero is always allowed on any quadrant")
    void reinforcementStandDownAlwaysAllowed() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(new CommandEnvelope(
                GUNNER_SESSION, 1L, StationCommandKinds.SHIELD_SET_REINFORCEMENT, handle(),
                tactical.id(), new CommandTarget.OnRegion(ShieldRegion.AFT),
                new CommandPayload.ShieldReinforcementPayload(0)), now);
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());
    }

    @Test
    @DisplayName("frequency, reinforcement, and overcharge submitted in one tick all land")
    void differentShieldKindsDoNotSupersedeEachOther() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(frequencyEnvelope(GUNNER_SESSION, 1L, tactical, 640), now);
        bus.submit(reinforcementEnvelope(GUNNER_SESSION, 2L, tactical, 300), now);
        bus.submit(overchargeEnvelope(GUNNER_SESSION, 3L, tactical, 1300), now);
        List<CommandAcknowledgement> acknowledged = bus.drain(now);
        assertTrue(acknowledged.stream().noneMatch(ack -> ack.status() == CommandStatus.SUPERSEDED),
                "coalescing is per kind and region, so three different kinds must all survive");
        var region = shields.snapshot(ship).orElseThrow().region(ShieldRegion.FORWARD);
        assertEquals(640, region.targetFrequencyDeciGhz());
        assertEquals(300, region.reinforcementPermille());
        assertEquals(1300, region.overchargeTargetPermille());
    }

    @Test
    @DisplayName("same-tick commands on different regions do not coalesce into one another")
    void sameKindDifferentRegionsBothLand() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(frequencyEnvelope(GUNNER_SESSION, 1L, tactical, 300), now);
        bus.submit(regionFrequencyEnvelope(
                GUNNER_SESSION, 2L, tactical, ShieldRegion.AFT, 900), now);
        List<CommandAcknowledgement> acknowledged = bus.drain(now);
        assertTrue(acknowledged.stream().noneMatch(ack -> ack.status() == CommandStatus.SUPERSEDED));
        var bank = shields.snapshot(ship).orElseThrow();
        assertEquals(300, bank.region(ShieldRegion.FORWARD).targetFrequencyDeciGhz());
        assertEquals(900, bank.region(ShieldRegion.AFT).targetFrequencyDeciGhz());
    }

    @Test
    @DisplayName("a lease transfer mid-tick refuses the old holder's shield command in the same tick")
    void transferredLeaseRefusesTheStaleHolderSameTick() {
        crew.place(CHIEF, TACTICAL_CELL);
        seat(GUNNER_SESSION, GUNNER, tactical);
        seat(CHIEF_TACTICAL_SESSION, CHIEF, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(frequencyEnvelope(GUNNER_SESSION, 1L, tactical, 700), now);
        protocol.transfer(GUNNER_SESSION, CHIEF_TACTICAL_SESSION, stamp()).orElseThrow();
        bus.submit(frequencyEnvelope(CHIEF_TACTICAL_SESSION, 1L, tactical, 250), now);
        List<CommandAcknowledgement> acknowledged = bus.drain(now);
        assertTrue(acknowledged.stream().anyMatch(ack ->
                        ack.reason().filter(StationFaultCode.NO_CONTROL_LEASE::equals).isPresent()),
                "validation runs at drain against the lease that actually holds: " + acknowledged);
        assertEquals(250, shields.snapshot(ship).orElseThrow()
                        .region(ShieldRegion.FORWARD).targetFrequencyDeciGhz(),
                "only the holder at validation time may command the region");
    }

    @Test
    @DisplayName("a disconnect keeps commanded shield state and the reconnect must re-acquire")
    void reconnectKeepsCommandedStateAndNeedsAFreshLease() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp commanded = stamp();
        bus.submit(frequencyEnvelope(GUNNER_SESSION, 1L, tactical, 880), commanded);
        bus.submit(reinforcementEnvelope(GUNNER_SESSION, 2L, tactical, 400), commanded);
        bus.drain(commanded);

        protocol.disconnect(GUNNER, stamp());
        var afterDisconnect = shields.snapshot(ship).orElseThrow().region(ShieldRegion.FORWARD);
        assertEquals(880, afterDisconnect.targetFrequencyDeciGhz(),
                "commanded shield state is server-owned and outlives the session that set it");
        assertEquals(400, afterDisconnect.reinforcementPermille());

        // A reconnect is a new incarnation of the same actor's session. It inherits no lease.
        SessionKey reconnected = GUNNER_SESSION.reconnected();
        seat(reconnected, GUNNER, tactical);
        TickStamp afterReconnect = stamp();
        bus.submit(frequencyEnvelope(reconnected, 1L, tactical, 120), afterReconnect);
        assertEquals(StationFaultCode.NO_CONTROL_LEASE,
                bus.drain(afterReconnect).get(0).reason().orElseThrow());
        assertEquals(880, shields.snapshot(ship).orElseThrow()
                        .region(ShieldRegion.FORWARD).targetFrequencyDeciGhz(),
                "an unleased reconnect changes nothing");

        protocol.acquire(reconnected, stamp()).orElseThrow();
        TickStamp leased = stamp();
        bus.submit(frequencyEnvelope(reconnected, 2L, tactical, 120), leased);
        assertEquals(CommandStatus.APPLIED, bus.drain(leased).get(0).status());
        assertEquals(120, shields.snapshot(ship).orElseThrow()
                .region(ShieldRegion.FORWARD).targetFrequencyDeciGhz());
    }

    @Test
    @DisplayName("a seated tactical lease holder's colour command recolours the whole ship's bubble")
    void tacticalColourApplies() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        assertEquals(ShieldColour.BLUE, shields.snapshot(ship).orElseThrow().colour(), "shields start blue");
        TickStamp now = stamp();
        assertEquals(CommandStatus.ACCEPTED,
                bus.submit(colourEnvelope(GUNNER_SESSION, 1L, tactical, ShieldColour.GREEN), now).status());
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());
        assertEquals(ShieldColour.GREEN, shields.snapshot(ship).orElseThrow().colour());
    }

    @Test
    @DisplayName("science and engineering seats are refused the colour command by domain")
    void onlyShieldsSeatsMayRecolour() {
        seat(SCIENCE_SESSION, SCIENTIST, science);
        protocol.acquire(SCIENCE_SESSION, stamp()).orElseThrow();
        seat(CHIEF_SESSION, CHIEF, engineering);
        protocol.acquire(CHIEF_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(colourEnvelope(SCIENCE_SESSION, 1L, science, ShieldColour.AMBER), now);
        bus.submit(colourEnvelope(CHIEF_SESSION, 1L, engineering, ShieldColour.VIOLET), now);
        List<CommandAcknowledgement> acknowledged = bus.drain(now);
        assertEquals(2, acknowledged.size());
        for (CommandAcknowledgement ack : acknowledged) {
            assertEquals(StationFaultCode.NO_PERMISSION, ack.reason().orElseThrow(), ack.toString());
        }
        assertEquals(ShieldColour.BLUE, shields.snapshot(ship).orElseThrow().colour());
    }

    @Test
    @DisplayName("without a lease the colour command changes nothing")
    void colourWithoutLeaseChangesNothing() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        TickStamp now = stamp();
        bus.submit(colourEnvelope(GUNNER_SESSION, 1L, tactical, ShieldColour.GREEN), now);
        assertEquals(StationFaultCode.NO_CONTROL_LEASE, bus.drain(now).get(0).reason().orElseThrow());
        assertEquals(ShieldColour.BLUE, shields.snapshot(ship).orElseThrow().colour());
    }

    @Test
    @DisplayName("a colour aimed at one region is the wrong shape: the ship has one bubble")
    void colourNamingARegionIsMalformed() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        CommandAcknowledgement refused = bus.submit(new CommandEnvelope(
                GUNNER_SESSION, 1L, StationCommandKinds.SHIELD_SET_COLOUR, handle(), tactical.id(),
                new CommandTarget.OnRegion(ShieldRegion.PORT),
                new CommandPayload.ShieldColourPayload(ShieldColour.GREEN)), stamp());
        assertEquals(StationFaultCode.MALFORMED, refused.reason().orElseThrow());
        assertEquals(ShieldColour.BLUE, shields.snapshot(ship).orElseThrow().colour());
    }

    @Test
    @DisplayName("two same-tick colours coalesce, the newer winning, without touching region commands")
    void colourCoalescesAndLeavesRegionCommandsAlone() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(colourEnvelope(GUNNER_SESSION, 1L, tactical, ShieldColour.AMBER), now);
        bus.submit(frequencyEnvelope(GUNNER_SESSION, 2L, tactical, 640), now);
        bus.submit(colourEnvelope(GUNNER_SESSION, 3L, tactical, ShieldColour.VIOLET), now);
        List<CommandAcknowledgement> acknowledged = bus.drain(now);
        assertEquals(1, acknowledged.stream().filter(ack -> ack.status() == CommandStatus.SUPERSEDED).count(),
                acknowledged.toString());
        var bank = shields.snapshot(ship).orElseThrow();
        assertEquals(ShieldColour.VIOLET, bank.colour(), "the newer desired colour wins");
        assertEquals(640, bank.region(ShieldRegion.FORWARD).targetFrequencyDeciGhz());
    }

    @Test
    @DisplayName("a seated tactical lease holder can stand every region down and raise them again")
    void tacticalShieldOffAndOn() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        var before = shields.snapshot(ship).orElseThrow();
        TickStamp off = stamp();
        bus.submit(enabledEnvelope(GUNNER_SESSION, 1L, tactical, false), off);
        assertEquals(CommandStatus.APPLIED, bus.drain(off).get(0).status());
        var down = shields.snapshot(ship).orElseThrow();
        for (ShieldRegion region : ShieldRegion.values()) {
            assertFalse(down.region(region).enabled(), region + " must be stood down");
            assertEquals(before.region(region).charge(), down.region(region).charge(),
                    region + " keeps its charge");
        }
        TickStamp on = stamp();
        bus.submit(enabledEnvelope(GUNNER_SESSION, 2L, tactical, true), on);
        assertEquals(CommandStatus.APPLIED, bus.drain(on).get(0).status());
        for (ShieldRegion region : ShieldRegion.values()) {
            assertTrue(shields.snapshot(ship).orElseThrow().region(region).enabled(),
                    region + " must be raised again");
        }
    }

    @Test
    @DisplayName("a stood-down shield asks the network for no recharge power and does not recharge")
    void standDownDeclaresNoDemand() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        // Drain the region while it is still up: a stood-down region absorbs nothing, so draining it
        // afterwards would leave nothing for the demand check to measure.
        shieldPower.applyTestImpact(handle(), ShieldRegion.FORWARD, 8, 500, stamp());
        tickShields();
        assertTrue(forwardDemandWatts() > 0, "the drained region asks for recharge power while it is up");

        TickStamp now = stamp();
        bus.submit(enabledEnvelope(GUNNER_SESSION, 1L, tactical, false), now);
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());
        double held = shields.snapshot(ship).orElseThrow().region(ShieldRegion.FORWARD).charge();
        tickShields();
        tickShields();
        assertEquals(0, forwardDemandWatts(), "a stood-down region declares no demand");
        assertEquals(held, shields.snapshot(ship).orElseThrow().region(ShieldRegion.FORWARD).charge(),
                "a stood-down region does not recharge");
    }

    @Test
    @DisplayName("standing down vents overcharge, so an OFF shield cannot keep heating, stressing or collapsing")
    void standDownVentsOvercharge() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        ShieldRegionState up = shields.snapshot(ship).orElseThrow().region(ShieldRegion.FORWARD);
        ShieldRegionState overcharged = new ShieldRegionState(
                ShieldRegion.FORWARD, up.capacity(), up.charge(), true, false, up.frequency(),
                up.emitters(), 0, 200, 800, 0, 0, 1300);
        assertTrue(shields.replaceRegions(ship, shields.snapshot(ship).orElseThrow().revision(),
                java.util.Map.of(ShieldRegion.FORWARD, overcharged)).isAvailable());

        TickStamp now = stamp();
        bus.submit(enabledEnvelope(GUNNER_SESSION, 1L, tactical, false), now);
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());
        for (int step = 0; step < 4; step++) {
            tickShields();
        }
        ShieldRegionState down = shields.snapshot(ship).orElseThrow().region(ShieldRegion.FORWARD);
        assertFalse(down.enabled());
        assertEquals(0, down.overcharge(), "overcharge is vented on stand-down");
        assertEquals(0, down.overchargeStress(), "and so is its stress");
        assertEquals(1000, down.overchargeTargetPermille(), "the commanded target returns to nominal");
        assertFalse(down.collapsed(), "an OFF shield does not collapse");
        assertEquals(up.charge(), down.charge(), "base charge is kept");
    }

    @Test
    @DisplayName("science and engineering seats are refused the shield ON/OFF command by domain")
    void onlyShieldsSeatsMayStandDown() {
        seat(SCIENCE_SESSION, SCIENTIST, science);
        protocol.acquire(SCIENCE_SESSION, stamp()).orElseThrow();
        seat(CHIEF_SESSION, CHIEF, engineering);
        protocol.acquire(CHIEF_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(enabledEnvelope(SCIENCE_SESSION, 1L, science, false), now);
        bus.submit(enabledEnvelope(CHIEF_SESSION, 1L, engineering, false), now);
        for (CommandAcknowledgement ack : bus.drain(now)) {
            assertEquals(StationFaultCode.NO_PERMISSION, ack.reason().orElseThrow(), ack.toString());
        }
        assertTrue(shields.snapshot(ship).orElseThrow().region(ShieldRegion.FORWARD).enabled());
    }

    @Test
    @DisplayName("without a lease the shield OFF command changes nothing")
    void shieldOffWithoutLeaseChangesNothing() {
        seat(GUNNER_SESSION, GUNNER, tactical);
        TickStamp now = stamp();
        bus.submit(enabledEnvelope(GUNNER_SESSION, 1L, tactical, false), now);
        assertEquals(StationFaultCode.NO_CONTROL_LEASE, bus.drain(now).get(0).reason().orElseThrow());
        assertTrue(shields.snapshot(ship).orElseThrow().region(ShieldRegion.FORWARD).enabled());
    }

    @Test
    @DisplayName("a client-origin ON/OFF is refused before any state is read")
    void clientOriginCannotStandTheShieldDown() {
        assertEquals(ShieldFaultCode.UNAUTHORIZED_ORIGIN,
                shieldPower.setEnabled(ShieldCommandOrigin.CLIENT, handle(), false)
                        .fault().orElseThrow().code());
        assertTrue(shields.snapshot(ship).orElseThrow().region(ShieldRegion.FORWARD).enabled());
    }

    @Test
    @DisplayName("a privileged test impact absorbs energy and drains the region's charge")
    void privilegedImpactDrainsCharge() {
        double before = shields.snapshot(ship).orElseThrow()
                .region(ShieldRegion.FORWARD).charge();
        var outcome = shieldPower.applyTestImpact(
                handle(), ShieldRegion.FORWARD, 8, 500, stamp());
        assertTrue(outcome.isAvailable());
        double after = shields.snapshot(ship).orElseThrow()
                .region(ShieldRegion.FORWARD).charge();
        assertTrue(after < before, "absorption must drain charge");
        assertEquals(after, outcome.orElseThrow().next().charge());
    }

    private void seat(SessionKey key, ActorKey actor, StationDescriptor station) {
        protocol.openSession(
                key, actor, handle(), station.id(), StationAccessMode.PHYSICAL, stamp())
                .orElseThrow();
    }

    private CommandEnvelope overchargeEnvelope(
            SessionKey session, long sequence, StationDescriptor station, int permille) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.SHIELD_SET_OVERCHARGE, handle(),
                station.id(), new CommandTarget.OnRegion(ShieldRegion.FORWARD),
                new CommandPayload.ShieldOverchargePayload(permille));
    }

    private CommandEnvelope frequencyEnvelope(
            SessionKey session, long sequence, StationDescriptor station, int targetDeciGhz) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.SHIELD_SET_FREQUENCY, handle(),
                station.id(), new CommandTarget.OnRegion(ShieldRegion.FORWARD),
                new CommandPayload.ShieldFrequencyPayload(targetDeciGhz));
    }

    private CommandEnvelope regionFrequencyEnvelope(
            SessionKey session,
            long sequence,
            StationDescriptor station,
            ShieldRegion region,
            int targetDeciGhz) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.SHIELD_SET_FREQUENCY, handle(),
                station.id(), new CommandTarget.OnRegion(region),
                new CommandPayload.ShieldFrequencyPayload(targetDeciGhz));
    }

    private CommandEnvelope reinforcementEnvelope(
            SessionKey session, long sequence, StationDescriptor station, int permille) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.SHIELD_SET_REINFORCEMENT, handle(),
                station.id(), new CommandTarget.OnRegion(ShieldRegion.FORWARD),
                new CommandPayload.ShieldReinforcementPayload(permille));
    }

    private CommandEnvelope colourEnvelope(
            SessionKey session, long sequence, StationDescriptor station, ShieldColour colour) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.SHIELD_SET_COLOUR, handle(),
                station.id(), CommandTarget.NONE, new CommandPayload.ShieldColourPayload(colour));
    }

    private int forwardDemandWatts() {
        return shieldPower.last(ship).orElseThrow().region(ShieldRegion.FORWARD).orElseThrow().demandWatts();
    }

    private CommandEnvelope enabledEnvelope(
            SessionKey session, long sequence, StationDescriptor station, boolean enabled) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.SHIELD_SET_ENABLED, handle(),
                station.id(), CommandTarget.NONE, new CommandPayload.ShieldEnabledPayload(enabled));
    }

    private void tickShields() {
        TickStamp now = stamp();
        shieldPower.declareDemand(handle(), now);
        topology.pumpTopology();
        allocation.solve(handle(), now);
        shieldPower.step(handle(), now);
        shieldPower.commitQueued(handle(), now);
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
        shields.onLifecycleTransition(appear);
        shields.onLifecycleTransition(activate);
        shieldPower.onLifecycleTransition(appear);
        shieldPower.onLifecycleTransition(activate);
        return key;
    }

    private ComponentRecord register(ComponentTypeId type, BlockCell cell, int declared) {
        return components.register(
                ship,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, 16, true)),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private ComponentRecord registerEmitter(BlockCell cell) {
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

    /** The fast Issue #21 tuning the shield handler tests run under. */
    private static final class ShieldPowerSystemTuning {
        private ShieldPowerSystemTuning() {
        }

        static ShieldTuning test() {
            return new ShieldTuning(
                    32, 8, 1500, 25, 100, 2, 1, 20, 40, 60, true,
                    100, 5, 10, 60, 120, 5, 8, 4, 2, 10, 6, 8);
        }

        /** Maximum reinforcement 800 permille, low enough that a test can exceed it. */
        static ShieldFrequencyTuning testFrequency() {
            return new ShieldFrequencyTuning(
                    0, 200, 5, 20, 50, 500, 200, 50, 0, 800, 40, 250);
        }
    }
}

package dev.voidcraft.domain.station;

import dev.voidcraft.domain.ship.NoForeignShips;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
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
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Mirrors {@link ShieldStationHandlersTest}: {@code weapon.request_fire} really moves through the
 * shared station path (role, lease, rate, sequence, current-state validation).
 */
class WeaponFireHandlerTest {

    private static final ActorKey GUNNER = new ActorKey(31);
    private static final ActorKey SCIENTIST = new ActorKey(33);
    private static final SessionKey GUNNER_SESSION = new SessionKey(900, 1);
    private static final SessionKey SCIENCE_SESSION = new SessionKey(950, 1);
    private static final ModelVector FORWARD = new ModelVector(1, 0, 0);
    private static final BlockCell TACTICAL_CELL = new BlockCell(0, 0, 0);
    private static final BlockCell SCIENCE_CELL = new BlockCell(0, 0, 40);
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    private ComponentRegistry components;
    private WeaponSystem weapons;
    private StationRegistry stations;
    private StationProtocol protocol;
    private StationCommandBus bus;
    private StationTestSupport.MovableCrew crew;
    private StationDescriptor tactical;
    private StationDescriptor science;
    private ShipKey ship;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        WeaponTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        components = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                components, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(components, topology, Optional.empty());
        ShieldSystem shields = new ShieldSystem(components, Optional.empty());
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                components, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
        components.addListener(topology);
        components.addListener(allocation);

        ship = admit();
        ShipHandle handle = handle();
        ShipFrame frame = new ShipFrame(OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
        SingleShipPorts ports = new SingleShipPorts(handle, frame);
        DamageEngine damage = new DamageEngine(
                ports, ports, ports, components, shields, shieldPower,
                new MaterialCatalog(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()), new BoundedInvalidationQueue(64), Optional.empty());
        weapons = new WeaponSystem(
                components, allocation, damage, ports, ports, NoForeignShips.INSTANCE, Optional.empty());

        crew = new StationTestSupport.MovableCrew();
        stations = new StationRegistry();
        protocol = new StationProtocol(stations, StationPolicy.standard(), StationPermissions.standard(), crew);
        bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        // StationCommandBus.start() requires every declared kind to have a handler, so every
        // other subsystem's handler must be registered too, exactly like ShieldStationHandlersTest.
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
        bus.register(new FlakBarrageHandler(components, weapons, FireCommandObserver.NONE,
                dev.voidcraft.domain.firecontrol.SeatAim.NONE));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.WEAPON_SET_ENGAGE_ALL));
        // This suite never submits a launcher or point-defense command; both real handlers exist
        // only to satisfy start()'s "every declared kind has a handler" invariant now that
        // Issue #26 registers those two kinds too, exactly as the shield handlers do above for
        // the kinds Issue #21 registered.
        dev.voidcraft.domain.projectile.ProjectileRegistry projectiles =
                new dev.voidcraft.domain.projectile.ProjectileRegistry();
        dev.voidcraft.domain.launcher.LauncherSystem launchers =
                new dev.voidcraft.domain.launcher.LauncherSystem(components, allocation, projectiles, ports);
        bus.register(new LauncherFireHandler(components, launchers));
        dev.voidcraft.domain.pointdefense.PointDefenseSystem pointDefense =
                new dev.voidcraft.domain.pointdefense.PointDefenseSystem(
                        components, allocation, projectiles, ports);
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
        bus.register(StationTestSupport.unexercised(StationCommandKinds.NAV_SET_ROUTE));
        // ADR-0119: tractor designations exist globally, but this suite does not exercise them.
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRACTOR_SELECT_TARGET));
        bus.register(StationTestSupport.unexercised(StationCommandKinds.TRACTOR_RELEASE_TARGET));
        // #976 declares Engineering's emergency power mode; this suite submits none.
        bus.register(StationTestSupport.unexercised(StationCommandKinds.POWER_SET_EMERGENCY_MODE));
        // ADR-0187 declares the Helm's SLIPSTREAM; this suite submits none.
        bus.register(StationTestSupport.unexercised(StationCommandKinds.NAV_SLIPSTREAM));
        bus.start();

        protocol.observe(handle);
        tactical = stations.bind(ship, StationRoles.TACTICAL, TACTICAL_CELL, ControlSharing.EXCLUSIVE, stamp());
        science = stations.bind(ship, StationRoles.SCIENCE, SCIENCE_CELL, ControlSharing.SHARED, stamp());
        crew.place(GUNNER, TACTICAL_CELL);
        crew.place(SCIENTIST, SCIENCE_CELL);
    }

    @Test
    @DisplayName("a seated tactical lease holder's fire command applies")
    void tacticalFireApplies() {
        ComponentRecord weapon = registerReadyBeam();
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();

        assertEquals(CommandStatus.ACCEPTED,
                bus.submit(fireEnvelope(GUNNER_SESSION, 1L, tactical, weapon.key(), FORWARD), now).status());
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());
    }

    @Test
    @DisplayName("Issue #716: a Barrage goes through the same station path, and a non-flak mount is refused it")
    void barrageIsTheSamePathAndRefusedOffAFlakCannon() {
        ComponentRecord weapon = registerReadyBeam();
        seat(SCIENCE_SESSION, SCIENTIST, science);
        protocol.acquire(SCIENCE_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(barrageEnvelope(SCIENCE_SESSION, 1L, science, weapon.key()), now);
        assertEquals(StationFaultCode.NO_PERMISSION, bus.drain(now).get(0).reason().orElseThrow(),
                "the WEAPONS domain is Tactical's, for a Barrage as for a shot");

        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        now = stamp();
        assertEquals(CommandStatus.ACCEPTED,
                bus.submit(barrageEnvelope(GUNNER_SESSION, 2L, tactical, weapon.key()), now).status());
        assertEquals(StationFaultCode.TARGET_UNAVAILABLE, bus.drain(now).get(0).reason().orElseThrow(),
                "only a Capital flak cannon fires a Barrage");
    }

    private CommandEnvelope barrageEnvelope(
            SessionKey session, long sequence, StationDescriptor station, ComponentKey weapon) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.WEAPON_REQUEST_BARRAGE, handle(),
                station.id(), new CommandTarget.OnComponent(weapon),
                new CommandPayload.WeaponFireRequestPayload(FORWARD));
    }

    @Test
    @DisplayName("a science-seated actor is refused a fire command by domain")
    void scienceCannotCommandWeapons() {
        ComponentRecord weapon = registerReadyBeam();
        seat(SCIENCE_SESSION, SCIENTIST, science);
        protocol.acquire(SCIENCE_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();

        bus.submit(fireEnvelope(SCIENCE_SESSION, 1L, science, weapon.key(), FORWARD), now);

        assertEquals(StationFaultCode.NO_PERMISSION, bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("without a lease the same fire command is refused")
    void withoutLeaseFireIsRefused() {
        ComponentRecord weapon = registerReadyBeam();
        seat(GUNNER_SESSION, GUNNER, tactical);
        TickStamp now = stamp();

        bus.submit(fireEnvelope(GUNNER_SESSION, 1L, tactical, weapon.key(), FORWARD), now);

        assertEquals(StationFaultCode.NO_CONTROL_LEASE, bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("an unknown weapon key is refused as an unavailable target")
    void unknownWeaponIsRefused() {
        ComponentRecord weapon = registerReadyBeam();
        components.remove(weapon.key(), weapon.ship(), weapon.revision(), ComponentCause.FIXTURE, stamp());
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();

        bus.submit(fireEnvelope(GUNNER_SESSION, 1L, tactical, weapon.key(), FORWARD), now);

        assertEquals(StationFaultCode.TARGET_UNAVAILABLE, bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("an empty capacitor is refused as an insufficient resource")
    void insufficientChargeIsRefused() {
        ComponentRecord weapon = registerWeapon(
                WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, FORWARD, WeaponState.initial());
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();

        bus.submit(fireEnvelope(GUNNER_SESSION, 1L, tactical, weapon.key(), FORWARD), now);

        assertEquals(StationFaultCode.INSUFFICIENT_RESOURCE, bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("an out-of-arc aim on a spinal mount is refused as an unavailable component")
    void outOfArcIsRefused() {
        ComponentRecord weapon = registerWeapon(
                WeaponTypes.SPINAL_MOUNT, WeaponKind.SPINAL, FORWARD, readySpinalState());
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();

        bus.submit(fireEnvelope(GUNNER_SESSION, 1L, tactical, weapon.key(), new ModelVector(0, 1, 0)), now);

        assertEquals(StationFaultCode.COMPONENT_UNAVAILABLE, bus.drain(now).get(0).reason().orElseThrow());
    }

    private ComponentRecord registerReadyBeam() {
        return registerWeapon(WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, FORWARD, readyBeamState());
    }

    private ComponentRecord registerWeapon(
            dev.voidcraft.model.component.ComponentTypeId type, WeaponKind kind,
            ModelVector forward, WeaponState state) {
        WeaponExtension extension = new WeaponExtension(type, kind, 500, state);
        return components.register(
                ship,
                type,
                new ComponentPlacement(ModelPoint.ORIGIN.containingCell(), forward),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private static WeaponState readyBeamState() {
        var tuning = dev.voidcraft.model.weapon.WeaponTuning.beamDefaults();
        return new WeaponState(tuning.capacitorCapacity(), 0, 0, dev.voidcraft.model.power.ThermalAlarmLevel.NOMINAL);
    }

    private static WeaponState readySpinalState() {
        var tuning = dev.voidcraft.model.weapon.WeaponTuning.spinalDefaults();
        return new WeaponState(tuning.capacitorCapacity(), 0, 0, dev.voidcraft.model.power.ThermalAlarmLevel.NOMINAL);
    }

    private void seat(SessionKey key, ActorKey actor, StationDescriptor station) {
        protocol.openSession(key, actor, handle(), station.id(), StationAccessMode.PHYSICAL, stamp())
                .orElseThrow();
    }

    private CommandEnvelope fireEnvelope(
            SessionKey session, long sequence, StationDescriptor station, ComponentKey weapon, ModelVector aim) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.WEAPON_REQUEST_FIRE, handle(),
                station.id(), new CommandTarget.OnComponent(weapon),
                new CommandPayload.WeaponFireRequestPayload(aim));
    }

    private ShipKey admit() {
        return new ShipKey(1);
    }

    private ShipHandle handle() {
        return new ShipHandle(ship, ShipEpoch.INITIAL.next().next());
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }

    /** A single fixed-frame ship for every port {@code DamageEngine} needs. */
    private static final class SingleShipPorts
            implements ShipDirectory, ShipStatePort, ShipBlockPort {

        private final ShipHandle handle;
        private final ShipFrame frame;

        SingleShipPorts(ShipHandle handle, ShipFrame frame) {
            this.handle = handle;
            this.frame = frame;
        }

        @Override
        public ShipResult<ShipHandle> resolve(ShipKey ship) {
            return ship.equals(handle.ship())
                    ? ShipResult.of(handle)
                    : ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN));
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey ship) {
            return ShipResult.of(ShipLifecycleState.ACTIVE);
        }

        @Override
        public Set<ShipHandle> activeShips() {
            return Set.of(handle);
        }

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
            return ShipResult.of(frame);
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
            throw new UnsupportedOperationException("not needed by WeaponFireHandlerTest");
        }

        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
            // No extent: the own-hull walk runs its full reach, as it did before it was clipped to one.
            return ShipResult.unavailable(dev.voidcraft.model.fault.ShipFault.of(
                    dev.voidcraft.model.fault.FaultCode.SHIP_NOT_LOADED, ship));
        }

        @Override
        public long maxSampleRegionCells() {
            return 32_768L;
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
            return ShipResult.of(BlockSample.empty(cell));
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
            throw new UnsupportedOperationException("not needed by WeaponFireHandlerTest");
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not needed by WeaponFireHandlerTest");
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not needed by WeaponFireHandlerTest");
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
            // no-op
        }
    }
}

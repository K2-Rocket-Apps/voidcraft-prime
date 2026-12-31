package dev.voidcraft.domain.station;

import dev.voidcraft.domain.ship.NoForeignShips;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.firecontrol.SeatAim;
import dev.voidcraft.domain.launcher.LauncherSystem;
import dev.voidcraft.model.projectile.ProjectileAim;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseSystem;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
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
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Mirrors {@link WeaponFireHandlerTest}: {@code launcher.request_launch} really moves through the
 * shared station path (role, lease, rate, sequence, current-state validation).
 */
class LauncherFireHandlerTest {

    private static final ActorKey GUNNER = new ActorKey(41);
    private static final ActorKey SCIENTIST = new ActorKey(43);
    private static final SessionKey GUNNER_SESSION = new SessionKey(910, 1);
    private static final SessionKey SCIENCE_SESSION = new SessionKey(960, 1);
    private static final ModelVector FORWARD = new ModelVector(1, 0, 0);
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final BlockCell TACTICAL_CELL = new BlockCell(0, 0, 0);
    private static final BlockCell SCIENCE_CELL = new BlockCell(0, 0, 40);
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    private ComponentRegistry components;
    private LauncherSystem launchers;
    private final ProjectileAim choice = new ProjectileAim(new ModelVector(2, 4, 5), Rotation.IDENTITY);
    private ProjectileRegistry projectiles;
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
        LauncherTypes.registerInto(catalog);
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
        StationTestSupport.SingleShipPorts ports = new StationTestSupport.SingleShipPorts(handle, frame);
        projectiles = new ProjectileRegistry();
        launchers = new LauncherSystem(components, allocation, projectiles, ports);

        crew = new StationTestSupport.MovableCrew();
        stations = new StationRegistry();
        protocol = new StationProtocol(stations, StationPolicy.standard(), StationPermissions.standard(), crew);
        bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        // StationCommandBus.start() requires every declared kind to have a handler, so every
        // other subsystem's handler must be registered too, exactly like WeaponFireHandlerTest.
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
        // Neither a weapon fire nor a point-defense mode command is ever submitted by this suite;
        // both real handlers exist only to satisfy start()'s "every declared kind has a handler"
        // invariant, exactly as WeaponFireHandlerTest does for the shield/reactor kinds it never
        // submits either.
        DamageEngine weaponDamage = new DamageEngine(
                ports, ports, ports, components, shields, shieldPower,
                new MaterialCatalog(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()), new BoundedInvalidationQueue(64), Optional.empty());
        WeaponSystem weapons = new WeaponSystem(
                components, allocation, weaponDamage, ports, ports, NoForeignShips.INSTANCE, Optional.empty());
        bus.register(new WeaponFireHandler(components, weapons));
        PointDefenseSystem pointDefense = new PointDefenseSystem(components, allocation, projectiles, ports);
        bus.register(new PointDefenseModeHandler(components, pointDefense));
        SeatAim aim = (session, firingShip, at) -> Optional.of(new SeatAim.Target(ModelPoint.ORIGIN,
                target().ship(), new ContactToken(4L), 1.0, Optional.empty(), Optional.of(choice)));
        bus.register(new LauncherFireHandler(components, launchers, FireCommandObserver.NONE, aim));
        // Issue #30 declares an atmosphere door kind this suite never submits either; start()'s
        // "every declared kind has a handler" invariant still needs one registered.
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

        protocol.observe(handle);
        tactical = stations.bind(ship, StationRoles.TACTICAL, TACTICAL_CELL, ControlSharing.EXCLUSIVE, stamp());
        science = stations.bind(ship, StationRoles.SCIENCE, SCIENCE_CELL, ControlSharing.SHARED, stamp());
        crew.place(GUNNER, TACTICAL_CELL);
        crew.place(SCIENTIST, SCIENCE_CELL);
    }

    @Test
    @DisplayName("a seated tactical lease holder's launch command applies")
    void tacticalLaunchApplies() {
        ComponentRecord launcher = registerLauncher(readyState());
        registerMagazine(launcher.key(), new MagazineState(3, 0, MunitionKind.MISSILE));
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();

        assertEquals(CommandStatus.ACCEPTED,
                bus.submit(
                    launchEnvelope(
                        GUNNER_SESSION, 1L, tactical, launcher.key(), Optional.of(target()), FORWARD),
                        now)
                        .status());
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());
        launchers.resolveLaunches(handle(), now);
        assertEquals(DamageProvenance.station(GUNNER, ship, GUNNER_SESSION),
                projectiles.ownedByShip(ship).get(0).provenance().orElseThrow());
        assertEquals(Optional.of(choice), projectiles.ownedByShip(ship).get(0).guidanceAim());
    }

    @Test
    void aDifferentTargetCannotInheritTheSeatsChosenPoint() {
        ComponentRecord launcher = registerLauncher(readyState());
        registerMagazine(launcher.key(), new MagazineState(3, 0, MunitionKind.MISSILE));
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        bus.submit(launchEnvelope(GUNNER_SESSION, 1L, tactical, launcher.key(),
                Optional.of(new TargetRef(new ShipKey(100L))), FORWARD), now);
        assertEquals(CommandStatus.APPLIED, bus.drain(now).get(0).status());
        launchers.resolveLaunches(handle(), now);
        assertEquals(Optional.empty(), projectiles.ownedByShip(ship).get(0).guidanceAim());
    }

    @Test
    @DisplayName("a payload of the wrong shape for launcher.request_launch is malformed")
    void malformedPayloadIsRefused() {
        ComponentRecord launcher = registerLauncher(readyState());
        registerMagazine(launcher.key(), new MagazineState(3, 0, MunitionKind.MISSILE));
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();
        CommandEnvelope wrong = new CommandEnvelope(
                GUNNER_SESSION, 1L, StationCommandKinds.LAUNCHER_REQUEST_LAUNCH, handle(),
                tactical.id(), new CommandTarget.OnComponent(launcher.key()),
                new CommandPayload.WeaponFireRequestPayload(FORWARD));

        assertEquals(StationFaultCode.MALFORMED, bus.submit(wrong, now).reason().orElseThrow());
    }

    @Test
    @DisplayName("a science-seated actor is refused a launch command by domain")
    void scienceCannotCommandLaunchers() {
        ComponentRecord launcher = registerLauncher(readyState());
        registerMagazine(launcher.key(), new MagazineState(3, 0, MunitionKind.MISSILE));
        seat(SCIENCE_SESSION, SCIENTIST, science);
        protocol.acquire(SCIENCE_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();

        bus.submit(launchEnvelope(SCIENCE_SESSION, 1L, science, launcher.key(), Optional.of(target()), FORWARD), now);

        assertEquals(StationFaultCode.NO_PERMISSION, bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("without a lease the same launch command is refused")
    void withoutLeaseLaunchIsRefused() {
        ComponentRecord launcher = registerLauncher(readyState());
        registerMagazine(launcher.key(), new MagazineState(3, 0, MunitionKind.MISSILE));
        seat(GUNNER_SESSION, GUNNER, tactical);
        TickStamp now = stamp();

        bus.submit(launchEnvelope(GUNNER_SESSION, 1L, tactical, launcher.key(), Optional.of(target()), FORWARD), now);

        assertEquals(StationFaultCode.NO_CONTROL_LEASE, bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("an unknown launcher key is refused as an unavailable target")
    void unknownLauncherIsRefused() {
        ComponentRecord launcher = registerLauncher(readyState());
        registerMagazine(launcher.key(), new MagazineState(3, 0, MunitionKind.MISSILE));
        components.remove(launcher.key(), launcher.ship(), launcher.revision(), ComponentCause.FIXTURE, stamp());
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();

        bus.submit(launchEnvelope(GUNNER_SESSION, 1L, tactical, launcher.key(), Optional.of(target()), FORWARD), now);

        assertEquals(StationFaultCode.TARGET_UNAVAILABLE, bus.drain(now).get(0).reason().orElseThrow());
    }

    @Test
    @DisplayName("an empty magazine is refused as an insufficient resource")
    void emptyMagazineIsRefused() {
        ComponentRecord launcher = registerLauncher(readyState());
        registerMagazine(launcher.key(), new MagazineState(0, 0, MunitionKind.MISSILE));
        seat(GUNNER_SESSION, GUNNER, tactical);
        protocol.acquire(GUNNER_SESSION, stamp()).orElseThrow();
        TickStamp now = stamp();

        bus.submit(launchEnvelope(GUNNER_SESSION, 1L, tactical, launcher.key(), Optional.of(target()), FORWARD), now);

        assertEquals(StationFaultCode.INSUFFICIENT_RESOURCE, bus.drain(now).get(0).reason().orElseThrow());
    }

    private ComponentRecord registerLauncher(LauncherState state) {
        LauncherExtension extension = new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, MunitionKind.MISSILE, state);
        return components.register(
                ship,
                LauncherTypes.LAUNCHER_MOUNT,
                new ComponentPlacement(ModelPoint.ORIGIN.containingCell(), FORWARD),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private ComponentRecord registerMagazine(ComponentKey feedsLauncher, MagazineState state) {
        MagazineExtension extension = new MagazineExtension(
                LauncherTypes.MAGAZINE, Optional.of(feedsLauncher), MunitionKind.MISSILE, state);
        return components.register(
                ship,
                LauncherTypes.MAGAZINE,
                new ComponentPlacement(new BlockCell(1, 0, 0), UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    /** Cold, off cooldown, and served its launch power by the last allocation (Issue #239). */
    private static LauncherState readyState() {
        return new LauncherState(0, 0, ThermalAlarmLevel.NOMINAL, true);
    }

    private static TargetRef target() {
        return new TargetRef(new ShipKey(99L));
    }

    private void seat(SessionKey key, ActorKey actor, StationDescriptor station) {
        protocol.openSession(key, actor, handle(), station.id(), StationAccessMode.PHYSICAL, stamp())
                .orElseThrow();
    }

    private CommandEnvelope launchEnvelope(
            SessionKey session, long sequence, StationDescriptor station, ComponentKey launcher,
            Optional<TargetRef> target, ModelVector aim) {
        return new CommandEnvelope(
                session, sequence, StationCommandKinds.LAUNCHER_REQUEST_LAUNCH, handle(),
                station.id(), new CommandTarget.OnComponent(launcher),
                new CommandPayload.LauncherFireRequestPayload(target, aim));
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
}

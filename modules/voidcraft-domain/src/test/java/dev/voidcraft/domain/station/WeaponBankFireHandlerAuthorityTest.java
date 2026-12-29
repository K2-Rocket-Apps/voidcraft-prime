package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.firecontrol.SeatAim;
import dev.voidcraft.domain.firecontrol.WeaponBankIndex;
import dev.voidcraft.domain.firecontrol.WeaponBankPlanner;
import dev.voidcraft.domain.launcher.LauncherSystem;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseSystem;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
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
import dev.voidcraft.domain.ship.NoForeignShips;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.domain.weapon.FlakLaunch;
import dev.voidcraft.domain.weapon.WeaponCommandOrigin;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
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
import dev.voidcraft.model.firecontrol.AimMode;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherFault;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.ProjectileAim;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.sensor.ContactToken;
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
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponFault;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponResult;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.weapon.WeaponTuning;
import dev.voidcraft.model.station.StationSession;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #272 (ADR-0071): {@code weapon.request_bank_fire} through the real station pipeline — role,
 * lease, sequence and stage 9 — with the seat's target resolved from the admitted session alone.
 */
class WeaponBankFireHandlerAuthorityTest {

    private static final ActorKey GUNNER = new ActorKey(31);
    private static final ActorKey SECOND_GUNNER = new ActorKey(32);
    private static final ActorKey SCIENTIST = new ActorKey(33);
    private static final SessionKey GUNNER_SESSION = new SessionKey(900, 1);
    private static final SessionKey SECOND_SESSION = new SessionKey(910, 1);
    private static final SessionKey SCIENCE_SESSION = new SessionKey(950, 1);
    private static final BlockCell TACTICAL_CELL = new BlockCell(0, 0, 0);
    private static final BlockCell SECOND_TACTICAL_CELL = new BlockCell(0, 0, 10);
    private static final BlockCell SCIENCE_CELL = new BlockCell(0, 0, 40);
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final ShipKey OTHER_SHIP = new ShipKey(2);
    private static final ModelVector BOW = new ModelVector(0, 0, 1);
    private static final ModelVector PORT = new ModelVector(1, 0, 0);
    private static final ModelVector AFT = new ModelVector(0, 0, -1);
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    /** Where the designating seat believes its target is: a hundred metres off the bow. */
    private static final ModelPoint TARGET = new ModelPoint(0.5, 5.5, 100.5);

    private ComponentRegistry components;
    private WeaponSystem weapons;
    private LauncherSystem launchers;
    private Optional<ProjectileAim> guidanceAim = Optional.empty();
    private StationRegistry stations;
    private StationProtocol protocol;
    private StationCommandBus bus;
    private StationTestSupport.MovableCrew crew;
    private StationDescriptor tactical;
    private StationDescriptor secondTactical;
    private StationDescriptor science;
    private ShipKey ship;
    private Ports ports;
    private final Recording observed = new Recording();
    /** What the first gunner tracks beside its designation (ADR-0106). */
    private List<SeatAim.Target> tracks = List.of();
    /** Where the first gunner believes its designation is; a test may move it. */
    private ModelPoint designation = TARGET;
    private boolean unavailableOrder;
    private long tick = 1L;
    private long sequence;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        WeaponTypes.registerInto(catalog);
        LauncherTypes.registerInto(catalog);
        PointDefenseTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        components = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                components, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(components, topology, Optional.empty());
        ShieldSystem shields = new ShieldSystem(components, Optional.empty());
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                components, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
        ship = new ShipKey(1);
        ports = new Ports(handle(),
                new ShipFrame(OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0));
        DamageEngine damage = new DamageEngine(
                ports, ports, ports, components, shields, shieldPower,
                new MaterialCatalog(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()), new BoundedInvalidationQueue(64), Optional.empty());
        weapons = new WeaponSystem(components, allocation, damage, ports, ports, NoForeignShips.INSTANCE,
                Optional.empty());
        ProjectileRegistry projectiles = new ProjectileRegistry();
        weapons.useFlakLaunch(new FlakLaunch(projectiles, FlakLaunch.FuseRange.NONE, Optional.empty()));
        launchers = new LauncherSystem(components, allocation, projectiles, ports);
        PointDefenseSystem pointDefense = new PointDefenseSystem(components, allocation, projectiles, ports);
        WeaponBankIndex banks = new WeaponBankIndex(components);
        components.addCommitListener(banks);
        // The first gunner has designated a target; nobody else has. The fake answers by the session
        // it is handed, which is the admitted one, so it proves the handler asks for exactly that.
        SeatAim aim = new SeatAim() {
            @Override
            public Optional<Target> designated(StationSession session, ShipHandle seatShip, TickStamp now) {
                return session.key().equals(GUNNER_SESSION) && !unavailableOrder
                        ? Optional.of(new SeatAim.Target(designation, OTHER_SHIP, new ContactToken(7L),
                                1.0, Optional.empty(), guidanceAim))
                        : Optional.empty();
            }

            @Override
            public boolean requiresSolution(StationSession session, ShipHandle seatShip) {
                return unavailableOrder;
            }

            @Override
            public List<Target> tracked(StationSession session, ShipHandle seatShip, TickStamp now) {
                return session.key().equals(GUNNER_SESSION) ? tracks : List.of();
            }
        };

        crew = new StationTestSupport.MovableCrew();
        stations = new StationRegistry();
        protocol = new StationProtocol(stations, StationPolicy.standard(), StationPermissions.standard(), crew);
        bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        bus.register(new WeaponBankFireHandler(components, banks, weapons, launchers, aim, ports, ports, observed));
        bus.register(new PointDefenseModeAllHandler(components, pointDefense));
        for (StationCommandKind kind : StationCommandKinds.registered()) {
            if (!kind.equals(StationCommandKinds.WEAPON_REQUEST_BANK_FIRE)
                    && !kind.equals(StationCommandKinds.POINT_DEFENSE_SET_MODE_ALL)) {
                bus.register(StationTestSupport.unexercised(kind));
            }
        }
        bus.start();

        protocol.observe(handle());
        tactical = stations.bind(ship, StationRoles.TACTICAL, TACTICAL_CELL, ControlSharing.EXCLUSIVE, stamp());
        secondTactical = stations.bind(
                ship, StationRoles.TACTICAL, SECOND_TACTICAL_CELL, ControlSharing.EXCLUSIVE, stamp());
        science = stations.bind(ship, StationRoles.SCIENCE, SCIENCE_CELL, ControlSharing.SHARED, stamp());
        crew.place(GUNNER, TACTICAL_CELL);
        crew.place(SECOND_GUNNER, SECOND_TACTICAL_CELL);
        crew.place(SCIENTIST, SCIENCE_CELL);
    }

    @Test
    @DisplayName("a seated gunner's bank fire fires only the mounts that bear on its own designation")
    void onlyBearingMountsFire() {
        ComponentRecord bow = readyPhaser(new BlockCell(0, 5, 0), BOW);
        ComponentRecord port = readyPhaser(new BlockCell(2, 5, 0), PORT);
        ComponentRecord aft = readyPhaser(new BlockCell(4, 5, 0), AFT);
        seatAndLease(GUNNER_SESSION, GUNNER, tactical);

        CommandAcknowledgement ack = bankFire(GUNNER_SESSION, tactical, ship, BankSelector.ALL_BEARING,
                AimMode.DESIGNATION);

        assertEquals(CommandStatus.APPLIED, ack.status(), ack.toString());
        assertEquals(List.of(bow.key()), observed.fired());
        assertEquals(List.of(FireRefusal.NOT_BEARING, FireRefusal.NOT_BEARING), observed.refusals());
        assertFalse(charged(bow.key()), "the bearing array spent its shot");
        assertTrue(charged(port.key()) && charged(aft.key()), "the others were never asked to fire");
    }

    @Test
    void anUnavailableSalvoCannotBecomeABlindBankPress() {
        ComponentRecord bow = readyPhaser(new BlockCell(0, 5, 0), BOW);
        seatAndLease(GUNNER_SESSION, GUNNER, tactical);
        unavailableOrder = true;
        bankFire(GUNNER_SESSION, tactical, ship, BankSelector.ALL_BEARING, AimMode.DESIGNATION_OR_BORESIGHT);
        assertTrue(observed.fired().isEmpty());
        assertEquals(List.of(FireRefusal.NO_DESIGNATION), observed.refusals());
        assertTrue(charged(bow.key()));
        bankFire(GUNNER_SESSION, tactical, ship, BankSelector.ALL_BEARING, AimMode.BORESIGHT);
        assertEquals(List.of(bow.key()), observed.fired(), "explicit blind fire remains a separate choice");
    }

    @Test
    @DisplayName("ADR-0106: a TRACKED press fires at the designation and at the contact the seat tracks to port")
    void aTrackedPressFiresAtEveryTrackedContact() {
        ComponentRecord bow = readyPhaser(new BlockCell(0, 5, 0), BOW);
        ComponentRecord port = readyPhaser(new BlockCell(2, 5, 0), PORT);
        ComponentRecord aft = readyPhaser(new BlockCell(4, 5, 0), AFT);
        tracks = List.of(new SeatAim.Target(new ModelPoint(100.5, 5.5, 0.5), new ShipKey(3), new ContactToken(8L)));
        seatAndLease(GUNNER_SESSION, GUNNER, tactical);

        CommandAcknowledgement designationOnly = bankFire(GUNNER_SESSION, tactical, ship, BankSelector.ALL_BEARING,
                AimMode.DESIGNATION);
        assertEquals(CommandStatus.APPLIED, designationOnly.status(), designationOnly.toString());
        assertEquals(List.of(bow.key()), observed.fired(), "before: only the gun on the designation");

        // The bow gun is cycling now; the port gun, which had nothing to bear on, has not fired.
        observed.fired().clear();
        CommandAcknowledgement ack = bankFire(GUNNER_SESSION, tactical, ship, BankSelector.ALL_BEARING,
                AimMode.TRACKED);
        assertEquals(CommandStatus.APPLIED, ack.status(), ack.toString());
        assertEquals(List.of(port.key()), observed.fired(), "the port gun fires at the tracked contact to port");
        assertTrue(charged(aft.key()), "nothing is astern");
    }

    @Test
    @DisplayName("another seat's designation is not usable: a seat that holds none fires nothing at a target")
    void anotherSeatsDesignationIsNotUsed() {
        ComponentRecord bow = readyPhaser(new BlockCell(0, 5, 0), BOW);
        seatAndLease(GUNNER_SESSION, GUNNER, tactical);
        seatAndLease(SECOND_SESSION, SECOND_GUNNER, secondTactical);

        CommandAcknowledgement ack = bankFire(SECOND_SESSION, secondTactical, ship, BankSelector.ALL_BEARING,
                AimMode.DESIGNATION);

        assertEquals(StationFaultCode.COMPONENT_UNAVAILABLE, ack.reason().orElseThrow());
        assertTrue(observed.fired().isEmpty());
        assertEquals(List.of(FireRefusal.NO_DESIGNATION), observed.refusals());
        assertEquals(List.of(SECOND_SESSION), observed.plannedFor());
        assertTrue(charged(bow.key()), "nothing was spent");
    }

    @Test
    @DisplayName("the command may name only the seat's own ship; any other is unavailable and nothing is planned")
    void onlyTheSeatsOwnShip() {
        readyPhaser(new BlockCell(0, 5, 0), BOW);
        seatAndLease(GUNNER_SESSION, GUNNER, tactical);

        CommandAcknowledgement ack = bankFire(GUNNER_SESSION, tactical, OTHER_SHIP, BankSelector.ALL_BEARING,
                AimMode.DESIGNATION);

        assertEquals(StationFaultCode.TARGET_UNAVAILABLE, ack.reason().orElseThrow());
        assertTrue(observed.plannedFor().isEmpty(), "stage 9 refused it before the handler planned anything");
    }

    @Test
    @DisplayName("a seat without WEAPONS, and a seat without the lease, are refused by the pipeline")
    void roleAndLeaseAreChecked() {
        readyPhaser(new BlockCell(0, 5, 0), BOW);
        seatAndLease(SCIENCE_SESSION, SCIENTIST, science);
        assertEquals(StationFaultCode.NO_PERMISSION, bankFire(SCIENCE_SESSION, science, ship,
                BankSelector.ALL_BEARING, AimMode.BORESIGHT).reason().orElseThrow());

        protocol.openSession(GUNNER_SESSION, GUNNER, handle(), tactical.id(), StationAccessMode.PHYSICAL, stamp())
                .orElseThrow();
        assertEquals(StationFaultCode.NO_CONTROL_LEASE, bankFire(GUNNER_SESSION, tactical, ship,
                BankSelector.ALL_BEARING, AimMode.BORESIGHT).reason().orElseThrow());
        assertTrue(observed.plannedFor().isEmpty());
    }

    @Test
    @DisplayName("one envelope fans out to at most MAXIMUM_FAN_OUT mounts; the rest are held, not fired")
    void fanOutIsBounded() {
        for (int index = 0; index < WeaponBankPlanner.MAXIMUM_FAN_OUT + 6; index++) {
            readyPhaser(new BlockCell(index * 2, 5, 0), BOW);
        }
        seatAndLease(GUNNER_SESSION, GUNNER, tactical);

        CommandAcknowledgement ack = bankFire(GUNNER_SESSION, tactical, ship,
                new BankSelector.Bank(new WeaponBank(BankFamily.PHASER, BankSector.BOW)), AimMode.BORESIGHT);

        assertEquals(CommandStatus.APPLIED, ack.status());
        assertEquals(WeaponBankPlanner.MAXIMUM_FAN_OUT, observed.fired().size());
        assertEquals(6, observed.refusals().stream().filter(FireRefusal.FAN_OUT_LIMIT::equals).count());
    }

    @Test
    @DisplayName("a mount whose line meets the ship's own hull is refused OWN_HULL_IN_LINE; its neighbour fires")
    void theOwnHullInterlockHolds() {
        ComponentRecord blocked = readyPhaser(new BlockCell(0, 5, 0), BOW);
        ComponentRecord clear = readyPhaser(new BlockCell(4, 5, 0), BOW);
        ports.solid.add(new BlockCell(0, 5, 3));
        seatAndLease(GUNNER_SESSION, GUNNER, tactical);

        bankFire(GUNNER_SESSION, tactical, ship, BankSelector.ALL_BEARING, AimMode.BORESIGHT);

        assertEquals(List.of(clear.key()), observed.fired());
        assertEquals(List.of(FireRefusal.OWN_HULL_IN_LINE), observed.refusals());
        assertTrue(charged(blocked.key()), "the interlock spends nothing");
    }


    @Test
    @DisplayName("Issue #716: FIRE ALL fires a flak cannon whose arc holds the designation, with the guns that bear")
    void fireAllFiresAFlakCannonThatBears() {
        ComponentRecord flak = readyFlak(new BlockCell(0, 9, 0), UP);
        ComponentRecord bow = readyPhaser(new BlockCell(0, 5, 0), BOW);
        designation = new ModelPoint(0.5, 60.5, 0.5);
        seatAndLease(GUNNER_SESSION, GUNNER, tactical);

        CommandAcknowledgement ack = bankFire(GUNNER_SESSION, tactical, ship, BankSelector.ALL_BEARING,
                AimMode.DESIGNATION);

        assertEquals(CommandStatus.APPLIED, ack.status(), ack.toString());
        assertEquals(List.of(flak.key()), observed.fired(), "the cannon fired; the bow phaser does not bear overhead");
        assertTrue(charged(bow.key()), "the phaser was not asked");
        assertFalse(flakCharged(flak.key()), "the cannon spent its shot");
    }

    @Test
    @DisplayName("Issue #716: ENGAGE ALL's press, one mount-list key per flak slot, fires it under TRACKED aim")
    void aMountListPressFiresAFlakCannon() {
        readyPhaser(new BlockCell(0, 5, 0), BOW);
        ComponentRecord flak = readyFlak(new BlockCell(0, 9, 0), UP);
        designation = new ModelPoint(0.5, 60.5, 0.5);
        seatAndLease(GUNNER_SESSION, GUNNER, tactical);

        CommandAcknowledgement ack = bankFire(GUNNER_SESSION, tactical, ship,
                new BankSelector.Mount(FireMount.WEAPON, 2), AimMode.TRACKED);

        assertEquals(CommandStatus.APPLIED, ack.status(), ack.toString());
        assertEquals(List.of(flak.key()), observed.fired());
    }

    @Test
    @DisplayName("Issue #716: a flak cannon whose arc misses the designation is refused NOT_BEARING, charge kept")
    void aFlakCannonThatDoesNotBearIsRefusedByName() {
        ComponentRecord flak = readyFlak(new BlockCell(0, 9, 0), UP);
        seatAndLease(GUNNER_SESSION, GUNNER, tactical);

        CommandAcknowledgement ack = bankFire(GUNNER_SESSION, tactical, ship, BankSelector.ALL_BEARING,
                AimMode.DESIGNATION);

        assertEquals(StationFaultCode.COMPONENT_UNAVAILABLE, ack.reason().orElseThrow());
        assertTrue(observed.fired().isEmpty());
        assertEquals(List.of(FireRefusal.NOT_BEARING), observed.refusals());
        assertTrue(flakCharged(flak.key()), "nothing was spent");
    }

    @Test
    @DisplayName("Issue #716: a beam, phaser or face bank fire still never fires a flak cannon")
    void aFamilyOrBankFireLeavesFlakAlone() {
        ComponentRecord flak = readyFlak(new BlockCell(0, 9, 0), UP);
        readyPhaser(new BlockCell(0, 5, 0), BOW);
        designation = new ModelPoint(0.5, 60.5, 0.5);
        seatAndLease(GUNNER_SESSION, GUNNER, tactical);

        bankFire(GUNNER_SESSION, tactical, ship, new BankSelector.Family(BankFamily.BEAM), AimMode.DESIGNATION);
        bankFire(GUNNER_SESSION, tactical, ship, new BankSelector.Family(BankFamily.PHASER), AimMode.DESIGNATION);

        assertTrue(observed.fired().isEmpty());
        assertTrue(flakCharged(flak.key()));
    }

    @Test
    @DisplayName("a mount selector names one slot; a slot the ship lacks is unavailable at stage 9")
    void aMountSelectorNamesASlot() {
        readyPhaser(new BlockCell(0, 5, 0), BOW);
        ComponentRecord second = readyPhaser(new BlockCell(4, 5, 0), BOW);
        seatAndLease(GUNNER_SESSION, GUNNER, tactical);

        bankFire(GUNNER_SESSION, tactical, ship, new BankSelector.Mount(FireMount.WEAPON, 2), AimMode.BORESIGHT);
        assertEquals(List.of(second.key()), observed.fired());

        CommandAcknowledgement missing = bankFire(GUNNER_SESSION, tactical, ship,
                new BankSelector.Mount(FireMount.WEAPON, 9), AimMode.BORESIGHT);
        assertEquals(StationFaultCode.TARGET_UNAVAILABLE, missing.reason().orElseThrow());
    }

    @Test
    @DisplayName("the weapon system itself refuses a client-origin request, whatever path it came by")
    void clientOriginIsRefused() {
        ComponentRecord bow = readyPhaser(new BlockCell(0, 5, 0), BOW);
        WeaponResult<Void> result = weapons.requestFire(WeaponCommandOrigin.CLIENT, handle(), bow.key(), BOW,
                1L, stamp(), dev.voidcraft.domain.weapon.OwnHullInterlock.ENFORCED);
        assertEquals(WeaponFaultCode.WEAPON_UNKNOWN, result.fault().orElseThrow().code());
        assertTrue(charged(bow.key()));
    }

    @Test
    @DisplayName("PD AUTO ALL sets every point-defense mount; a light mount refuses MANUAL by name and keeps its mode")
    void pointDefenseModeAll() {
        ComponentRecord standard = pointDefense(new BlockCell(0, 8, 0), ComponentGrade.STANDARD);
        ComponentRecord light = pointDefense(new BlockCell(2, 8, 0), ComponentGrade.LIGHT);
        seatAndLease(GUNNER_SESSION, GUNNER, tactical);

        assertEquals(CommandStatus.APPLIED, modeAll(PointDefenseMode.MANUAL).status());
        assertEquals(PointDefenseMode.MANUAL, modeOf(standard.key()));
        assertEquals(PointDefenseState.initial().mode(), modeOf(light.key()), "a light mount has no manual mode");

        assertEquals(CommandStatus.APPLIED, modeAll(PointDefenseMode.OFF).status());
        assertEquals(PointDefenseMode.OFF, modeOf(standard.key()));
        assertEquals(PointDefenseMode.OFF, modeOf(light.key()));
    }

    // ------------------------------------------------------------------------------ fixture

    private CommandAcknowledgement modeAll(PointDefenseMode mode) {
        TickStamp now = stamp();
        bus.submit(new CommandEnvelope(GUNNER_SESSION, ++sequence, StationCommandKinds.POINT_DEFENSE_SET_MODE_ALL,
                handle(), tactical.id(), new CommandTarget.OnShip(ship),
                new CommandPayload.PointDefenseModeRequestPayload(mode)), now);
        return bus.drain(now).get(0);
    }

    private PointDefenseMode modeOf(ComponentKey key) {
        return ((PointDefenseExtension) components.get(key, ship).orElseThrow().extension().orElseThrow())
                .state().mode();
    }

    private ComponentRecord pointDefense(BlockCell cell, ComponentGrade grade) {
        return components.registerGraded(ship, PointDefenseTypes.MOUNT, grade, new ComponentPlacement(cell, BOW),
                grade.freshHealth(), ComponentOperatingState.OPERATIONAL,
                Optional.of(new PointDefenseExtension(PointDefenseTypes.MOUNT, PointDefenseState.initial())),
                ComponentCause.FIXTURE, stamp()).orElseThrow();
    }

    private CommandAcknowledgement bankFire(
            SessionKey session, StationDescriptor station, ShipKey named, BankSelector selector, AimMode aim) {
        TickStamp now = stamp();
        CommandAcknowledgement submitted = bus.submit(new CommandEnvelope(
                session, ++sequence, StationCommandKinds.WEAPON_REQUEST_BANK_FIRE, handle(), station.id(),
                new CommandTarget.OnShip(named), new CommandPayload.BankFirePayload(selector, aim)), now);
        if (submitted.status() == CommandStatus.REJECTED) {
            return submitted;
        }
        return bus.drain(now).get(0);
    }

    @Test
    void aBankPressCarriesItsSolvedAimThroughLaunch() {
        LauncherState ready = new LauncherState(0, 0, ThermalAlarmLevel.NOMINAL, true);
        MunitionKind kind = MunitionKind.MISSILE;
        ComponentRecord tube = components.register(ship, LauncherTypes.LAUNCHER_MOUNT,
                new ComponentPlacement(new BlockCell(0, 5, 0), BOW), new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, kind, ready)),
                ComponentCause.FIXTURE, stamp()).orElseThrow();
        components.register(ship, LauncherTypes.MAGAZINE,
                new ComponentPlacement(new BlockCell(1, 5, 0), UP), new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new MagazineExtension(LauncherTypes.MAGAZINE, Optional.of(tube.key()), kind,
                        new MagazineState(3, 0, kind))), ComponentCause.FIXTURE, stamp()).orElseThrow();
        seatAndLease(GUNNER_SESSION, GUNNER, tactical);
        guidanceAim = Optional.of(new ProjectileAim(new ModelVector(5, 1, -8), Rotation.IDENTITY));
        CommandAcknowledgement ack = bankFire(GUNNER_SESSION, tactical, ship, BankSelector.ALL_BEARING,
                AimMode.DESIGNATION);
        assertEquals(CommandStatus.APPLIED, ack.status(), ack.toString());

        ProjectileState launched = launchers.resolveLaunches(handle(), stamp()).get(0).orElseThrow();
        assertEquals(Optional.of(new TargetRef(OTHER_SHIP)), launched.target());
        assertEquals(guidanceAim, launched.guidanceAim());
        assertTrue(launched.provenance().isPresent());
    }

    private ComponentRecord readyPhaser(BlockCell cell, ModelVector facing) {
        WeaponTuning tuning = WeaponTuning.phaserArrayDefaults();
        return components.register(ship, WeaponTypes.PHASER_ARRAY, new ComponentPlacement(cell, facing),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(new WeaponExtension(WeaponTypes.PHASER_ARRAY, WeaponKind.PHASER_ARRAY, 500,
                        new WeaponState(tuning.capacitorCapacity(), 0, 0, ThermalAlarmLevel.NOMINAL))),
                ComponentCause.FIXTURE, stamp()).orElseThrow();
    }

    private ComponentRecord readyFlak(BlockCell cell, ModelVector facing) {
        ComponentGrade grade = ComponentGrade.LIGHT;
        WeaponTuning tuning = WeaponTuning.forKind(WeaponKind.FLAK, grade);
        return components.registerGraded(ship, WeaponTypes.FLAK_MOUNT, grade, new ComponentPlacement(cell, facing),
                grade.freshHealth(), ComponentOperatingState.OPERATIONAL,
                Optional.of(new WeaponExtension(WeaponTypes.FLAK_MOUNT, WeaponKind.FLAK, 500,
                        new WeaponState(tuning.capacitorCapacity(), 0, 0, ThermalAlarmLevel.NOMINAL))),
                ComponentCause.FIXTURE, stamp()).orElseThrow();
    }

    private boolean flakCharged(ComponentKey key) {
        WeaponExtension extension =
                (WeaponExtension) components.get(key, ship).orElseThrow().extension().orElseThrow();
        return extension.state().capacitorCharge()
                == WeaponTuning.forKind(WeaponKind.FLAK, ComponentGrade.LIGHT).capacitorCapacity();
    }

    private boolean charged(ComponentKey key) {
        WeaponExtension extension =
                (WeaponExtension) components.get(key, ship).orElseThrow().extension().orElseThrow();
        return extension.state().capacitorCharge() == WeaponTuning.phaserArrayDefaults().capacitorCapacity();
    }

    private void seatAndLease(SessionKey key, ActorKey actor, StationDescriptor station) {
        protocol.openSession(key, actor, handle(), station.id(), StationAccessMode.PHYSICAL, stamp()).orElseThrow();
        protocol.acquire(key, stamp()).orElseThrow();
    }

    private ShipHandle handle() {
        return new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL.next().next());
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }

    /** What the handler told the fire results, in order. */
    private static final class Recording implements BankFireObserver {
        private final List<ComponentKey> fired = new ArrayList<>();
        private final List<FireRefusal> refusals = new ArrayList<>();
        private final List<SessionKey> planned = new ArrayList<>();

        List<ComponentKey> fired() {
            return fired;
        }

        List<FireRefusal> refusals() {
            return refusals;
        }

        List<SessionKey> plannedFor() {
            return planned;
        }

        @Override
        public void onBankFirePlanned(SessionKey session, long sequence, ShipKey ship, BankSelector selector,
                List<Planned> refused, TickStamp tick) {
            planned.add(session);
            refused.forEach(each -> refusals.add(each.refusal()));
        }

        @Override
        public void onBankFireRefused(SessionKey session, long sequence, ShipKey ship,
                Optional<BankSelector> selector, FireRefusal refusal, TickStamp tick) {
            refusals.add(refusal);
        }

        @Override
        public void onBankWeaponShot(SessionKey session, long sequence, ShipKey ship, ComponentKey weapon,
                WeaponBank bank, Optional<WeaponFault> refusal, TickStamp tick) {
            if (refusal.isEmpty()) {
                fired.add(weapon);
            }
        }

        @Override
        public void onBankLaunch(SessionKey session, long sequence, ShipKey ship, ComponentKey launcher,
                WeaponBank bank, Optional<TargetRef> target, Optional<LauncherFault> refusal, TickStamp tick) {
            if (refusal.isEmpty()) {
                fired.add(launcher);
            }
        }
    }

    /** One ship at the origin, with a set of cells a test can make solid. */
    private static final class Ports implements ShipDirectory, ShipStatePort, ShipBlockPort {

        private final ShipHandle handle;
        private final ShipFrame frame;
        private final Set<BlockCell> solid = new HashSet<>();

        Ports(ShipHandle handle, ShipFrame frame) {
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
            throw new UnsupportedOperationException("not needed");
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
            return ShipResult.of(solid.contains(cell)
                    ? new BlockSample(cell, new BlockTypeId("minecraft", "stone"), true)
                    : BlockSample.empty(cell));
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
            // no-op
        }
    }
}

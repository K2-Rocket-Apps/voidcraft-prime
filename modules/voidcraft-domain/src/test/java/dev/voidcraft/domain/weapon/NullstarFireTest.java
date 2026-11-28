package dev.voidcraft.domain.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileLaunchEvent;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.ship.NoForeignShips;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.GuidanceMode;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponFault;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponResult;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/*
 * ADR-0174 D6: the 250,000 EU round these cases were written against was the capital round; the owner reduced capital
 * to 100,000 and gave the same round, unchanged, to the strategic class, so the cases follow the round.
 */
/** Nullstar mount: fire spends the capacitor and launches one guided round, never an instant ray. */
class NullstarFireTest {

    private static final ModelVector FORWARD = new ModelVector(1, 0, 0);
    private static final ShipKey HOSTILE = new ShipKey(99L);

    private ComponentRegistry registry;
    private ShieldSystem shields;
    private WeaponFireTestShipPorts ports;
    private WeaponRaycastFixture blocks;
    private DamageEngine damage;
    private WeaponSystem weapons;
    private ShipHandle handle;
    private ProjectileRegistry projectiles;
    private Optional<TargetRef> lock = Optional.of(new TargetRef(HOSTILE));
    private final List<ProjectileLaunchEvent> launches = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        WeaponTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        registry = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        shields = new ShieldSystem(registry, Optional.empty());
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
        blocks = new WeaponRaycastFixture();
        handle = new ShipHandle(blocks.ship().ship(), ShipEpoch.INITIAL);
        ShipFrame frame = new ShipFrame(
                WeaponRaycastFixture.OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
        ports = new WeaponFireTestShipPorts(handle, frame);
        damage = new DamageEngine(
                ports, ports, blocks, registry, shields, shieldPower,
                new MaterialCatalog(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()),
                new BoundedInvalidationQueue(64), Optional.empty());
        weapons = new WeaponSystem(
                registry, allocation, damage, ports, blocks, NoForeignShips.INSTANCE, Optional.empty());
        projectiles = new ProjectileRegistry();
        weapons.useNullstarLaunch(new NullstarLaunch(projectiles, firer -> lock,
                Optional.of(new ProjectileEffectHook() {
                    @Override
                    public void onLaunch(ProjectileLaunchEvent event) {
                        launches.add(event);
                    }
                })));
    }

    @Test
    void capitalFireSpawnsOneGuidedNullstarAndEmptiesCapacitor() {
        ComponentRecord mount = registerNullstar(ComponentGrade.STRATEGIC, ready(ComponentGrade.STRATEGIC));

        assertTrue(fire(mount).isAvailable());
        WeaponState after = state(mount);
        assertEquals(0, after.capacitorCharge());
        assertEquals(350, after.cooldownRemainingTicks());
        assertEquals(400, after.heat());

        assertTrue(resolve().isEmpty(), "no instant ray");
        List<ProjectileState> live = projectiles.allInDimension(WeaponRaycastFixture.OVERWORLD);
        assertEquals(1, live.size());
        ProjectileState round = live.get(0);
        assertEquals(Optional.of(ComponentGrade.STRATEGIC), ProjectileTuning.nullstarGrade(round.tuning()));
        assertEquals(250_000, round.tuning().warhead().energy());
        assertEquals(GuidanceMode.LOCK_FOLLOWING, round.tuning().guidanceMode());
        assertEquals(lock, round.target());
        assertEquals(mount.key(), round.sourceLauncher());
        assertEquals(1, launches.size());
        assertEquals(MunitionKind.NULLSTAR, launches.get(0).kind());
    }

    @Test
    void groundFireWithoutLockIsUnguidedTowardAimPoint() {
        lock = Optional.empty();
        ComponentRecord mount = registerNullstar(ComponentGrade.STANDARD, ready(ComponentGrade.STANDARD));

        fire(mount).orElseThrow();
        resolve();

        ProjectileState round = projectiles.allInDimension(WeaponRaycastFixture.OVERWORLD).get(0);
        assertEquals(GuidanceMode.UNGUIDED, round.tuning().guidanceMode());
        assertTrue(round.target().isEmpty());
        assertEquals(60_000, round.tuning().warhead().energy());
        assertTrue(round.velocity().x() > 0.0);
        assertEquals(0.0, round.velocity().y(), 1e-9);
        assertEquals(0.0, round.velocity().z(), 1e-9);
    }

    @Test
    void refusesWhenNotChargedCoolingOrCritical() {
        assertFault(WeaponFaultCode.INSUFFICIENT_CHARGE,
                fire(registerNullstar(ComponentGrade.STRATEGIC, WeaponState.initial())));
        assertFault(WeaponFaultCode.ON_COOLDOWN, fire(registerNullstar(ComponentGrade.STRATEGIC,
                new WeaponState(250_000, 0, 10, ThermalAlarmLevel.NOMINAL))));
        assertFault(WeaponFaultCode.OVERHEATED, fire(registerNullstar(ComponentGrade.STRATEGIC,
                new WeaponState(250_000, 900, 0, ThermalAlarmLevel.CRITICAL))));
        assertTrue(projectiles.allInDimension(WeaponRaycastFixture.OVERWORLD).isEmpty());
    }

    @Test
    void ownHullInterlockRefusesSelfLock() {
        lock = Optional.of(new TargetRef(handle.ship()));
        ComponentRecord mount = registerNullstar(ComponentGrade.LIGHT, ready(ComponentGrade.LIGHT));

        WeaponResult<Void> result = fire(mount);

        assertFault(WeaponFaultCode.OWN_HULL_IN_LINE, result);
        assertEquals(20_000, state(mount).capacitorCharge(), "a refused shot spends nothing");
    }

    @Test
    void secondFireWhileInFlightIsRefused() {
        ComponentRecord mount = registerNullstar(ComponentGrade.STRATEGIC, ready(ComponentGrade.STRATEGIC));
        fire(mount).orElseThrow();
        resolve();
        ComponentRecord spent = registry.get(mount.key(), mount.ship()).orElseThrow();
        registry.update(spent.key(), spent.ship(), spent.revision(), spent.health(), spent.operatingState(),
                Optional.of(new WeaponExtension(WeaponTypes.NULLSTAR_MOUNT, WeaponKind.NULLSTAR, 500,
                        ready(ComponentGrade.STRATEGIC))), ComponentCause.FIXTURE, stamp());

        WeaponResult<Void> again = fire(mount);

        assertFault(WeaponFaultCode.ON_COOLDOWN, again);
        assertEquals("NULLSTAR_IN_FLIGHT", again.fault().map(WeaponFault::detail).orElseThrow());
        assertEquals(1, projectiles.allInDimension(WeaponRaycastFixture.OVERWORLD).size());
    }

    @Test
    void unwiredWeaponSystemRefusesNullstarFire() {
        WeaponSystem bare = new WeaponSystem(registry,
                new PowerAllocationSystem(registry, new PowerNetworkSystem(registry,
                        new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new)),
                        Optional.empty()),
                damage, ports, blocks, NoForeignShips.INSTANCE, Optional.empty());
        ComponentRecord mount = registerNullstar(ComponentGrade.STRATEGIC, ready(ComponentGrade.STRATEGIC));

        assertFault(WeaponFaultCode.WEAPON_UNKNOWN,
                bare.requestFire(WeaponCommandOrigin.SERVER, handle, mount.key(), FORWARD, 1L, stamp()));
        assertEquals(250_000, state(mount).capacitorCharge());
    }

    @Test
    void mountTypeRoundTripsAndCodecCarriesTheKind() {
        assertEquals("voidcraft:weapon/nullstar_mount", WeaponTypes.NULLSTAR_MOUNT.toString());
        assertEquals(WeaponTypes.NULLSTAR_MOUNT, WeaponTypes.typeOf(WeaponKind.NULLSTAR));
        assertEquals(Optional.of(WeaponKind.NULLSTAR), WeaponTypes.kindOf(WeaponTypes.NULLSTAR_MOUNT));
        assertTrue(WeaponTypes.isMountType(WeaponTypes.NULLSTAR_MOUNT));
        assertEquals(ComponentGrade.all(), WeaponTypes.NULLSTAR_GRADES);
        WeaponExtensionCodec codec = new WeaponExtensionCodec(WeaponTypes.NULLSTAR_MOUNT);
        WeaponExtension extension = new WeaponExtension(WeaponTypes.NULLSTAR_MOUNT, WeaponKind.NULLSTAR, 500,
                new WeaponState(1234, 5, 6, ThermalAlarmLevel.WARNING));
        assertEquals(extension, codec.decode(codec.encode(extension), WeaponExtension.SCHEMA_VERSION));
    }

    private static void assertFault(WeaponFaultCode code, WeaponResult<Void> result) {
        assertFalse(result.isAvailable());
        assertEquals(code, result.fault().orElseThrow().code());
    }

    private WeaponResult<Void> fire(ComponentRecord mount) {
        return weapons.requestFire(WeaponCommandOrigin.SERVER, handle, mount.key(), FORWARD, 1L, stamp());
    }

    private List<?> resolve() {
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());
        return weapons.resolveFire(handle, stamp());
    }

    private WeaponState state(ComponentRecord mount) {
        return ((WeaponExtension) registry.get(mount.key(), mount.ship()).orElseThrow()
                .extension().orElseThrow()).state();
    }

    private static WeaponState ready(ComponentGrade grade) {
        WeaponTuning tuning = WeaponTuning.forKind(WeaponKind.NULLSTAR, grade);
        return new WeaponState(tuning.capacitorCapacity(), 0, 0, ThermalAlarmLevel.NOMINAL);
    }

    private int nextCell;

    private ComponentRecord registerNullstar(ComponentGrade grade, WeaponState state) {
        WeaponExtension extension = new WeaponExtension(WeaponTypes.NULLSTAR_MOUNT, WeaponKind.NULLSTAR, 500, state);
        return registry.registerGraded(
                blocks.ship().ship(),
                WeaponTypes.NULLSTAR_MOUNT,
                grade,
                new ComponentPlacement(new ModelPoint(0, 0, 2 * nextCell++).containingCell(), FORWARD),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private TickStamp stamp() {
        return new TickStamp(1L);
    }
}

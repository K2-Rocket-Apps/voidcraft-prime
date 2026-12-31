package dev.voidcraft.replication.tactical;

import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.launcher.LauncherSystem;
import dev.voidcraft.domain.launcher.LauncherTypes;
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
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.PlacedBlock;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * A real component registry carrying real weapon, launcher, magazine and point-defense records,
 * plus the real {@link WeaponSystem} and {@link LauncherSystem} whose request paths the readiness
 * report must agree with.
 *
 * <p>Mirrors {@code WeaponSystemFireTest} and {@code LauncherSystemTest}: no mocks, and the only
 * test doubles are the ship ports those two systems need to be constructed but that their request
 * paths never touch — every method of {@link UnusedShipPorts} throws, so a request path that
 * started reaching for world state would fail here rather than quietly pass.
 */
final class TacticalArmamentFixture {

    static final ModelVector FORWARD = new ModelVector(1, 0, 0);
    static final ModelVector UP = new ModelVector(0, 1, 0);
    static final int FREQUENCY_DECI_GHZ = 500;

    final ComponentRegistry components;
    final WeaponSystem weapons;
    final LauncherSystem launchers;
    private long tickCounter = 1L;
    private int nextCell;

    TacticalArmamentFixture() {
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
        UnusedShipPorts ports = new UnusedShipPorts();
        DamageEngine damage = new DamageEngine(
                ports, ports, ports, components, shields, shieldPower,
                new MaterialCatalog(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()), new BoundedInvalidationQueue(64),
                Optional.empty());
        weapons = new WeaponSystem(components, allocation, damage, ports, ports, ports, Optional.empty());
        launchers = new LauncherSystem(components, allocation, new ProjectileRegistry(), ports);
    }

    ComponentRecord weapon(ShipKey ship, WeaponKind kind, WeaponState state) {
        return weapon(ship, kind, state, FORWARD);
    }

    /** A weapon mount of any kind facing one ship-local direction (Issue #272's banks and bearings). */
    ComponentRecord weapon(ShipKey ship, WeaponKind kind, WeaponState state, ModelVector forward) {
        ComponentTypeId type = WeaponTypes.typeOf(kind);
        return register(ship, type, forward,
                new WeaponExtension(type, kind, FREQUENCY_DECI_GHZ, state));
    }

    ComponentRecord launcher(ShipKey ship, MunitionKind kind, LauncherState state) {
        return launcher(ship, kind, state, FORWARD);
    }

    /** A launcher facing one ship-local direction. */
    ComponentRecord launcher(ShipKey ship, MunitionKind kind, LauncherState state, ModelVector forward) {
        return register(ship, LauncherTypes.LAUNCHER_MOUNT, forward,
                new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, kind, state));
    }

    ComponentRecord magazine(ShipKey ship, ComponentKey feeds, MagazineState state) {
        return register(ship, LauncherTypes.MAGAZINE, UP, new MagazineExtension(
                LauncherTypes.MAGAZINE, Optional.of(feeds), state.loadedKind(), state));
    }

    ComponentRecord pointDefense(ShipKey ship, PointDefenseState state) {
        return register(ship, PointDefenseTypes.MOUNT, UP,
                new PointDefenseExtension(PointDefenseTypes.MOUNT, state));
    }

    /** Destroys a registered component the way damage does: state flips, extension passes through. */
    ComponentRecord destroy(ComponentRecord record) {
        return components.update(
                record.key(), record.ship(), record.revision(), new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED, record.extension(), ComponentCause.DAMAGE, tick())
                .orElseThrow();
    }

    /** Replaces a registered mount's extension, as its own system's solve step would. */
    ComponentRecord replaceExtension(ComponentRecord record, ComponentExtension next) {
        ComponentRecord current = components.get(record.key(), record.ship()).orElseThrow();
        return components.update(
                current.key(), current.ship(), current.revision(), current.health(),
                current.operatingState(), Optional.of(next), ComponentCause.EXPLICIT_MUTATION, tick())
                .orElseThrow();
    }

    TickStamp tick() {
        return new TickStamp(tickCounter++);
    }

    static WeaponState weaponState(int charge, int heat, int cooldown, ThermalAlarmLevel alarm) {
        return new WeaponState(charge, heat, cooldown, alarm);
    }

    /** A tube in this state that the last allocation served its launch power (Issue #239). */
    static LauncherState launcherState(int heat, int cooldown, ThermalAlarmLevel alarm) {
        return new LauncherState(heat, cooldown, alarm, true);
    }

    private ComponentRecord register(
            ShipKey ship, ComponentTypeId type, ModelVector forward,
            ComponentExtension extension) {
        return components.register(
                ship,
                type,
                new ComponentPlacement(new BlockCell(nextCell++, 0, 0), forward),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.FIXTURE,
                tick()).orElseThrow();
    }

    /** Ship ports the systems are constructed with and their request paths never call. */
    private static final class UnusedShipPorts
            implements ShipDirectory, ShipStatePort, ShipBlockPort, ShipLocatorPort {

        @Override
        public ShipResult<ShipHandle> resolve(ShipKey ship) {
            throw new UnsupportedOperationException("not exercised by a readiness request");
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey ship) {
            throw new UnsupportedOperationException("not exercised by a readiness request");
        }

        @Override
        public Set<ShipHandle> activeShips() {
            throw new UnsupportedOperationException("not exercised by a readiness request");
        }

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
            throw new UnsupportedOperationException("not exercised by a readiness request");
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
            throw new UnsupportedOperationException("not exercised by a readiness request");
        }

        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
            throw new UnsupportedOperationException("not exercised by a readiness request");
        }

        @Override
        public long maxSampleRegionCells() {
            return 32L;
        }

        @Override
        public Optional<ShipHandle> shipManagingChunkAt(DimensionKey dimension, WorldPoint point) {
            throw new UnsupportedOperationException("not exercised by a readiness request");
        }

        @Override
        public Optional<ShipBlockSite> shipOwningPlacedBlock(PlacedBlock block) {
            throw new UnsupportedOperationException("not exercised by a readiness request");
        }

        @Override
        public ShipResult<List<ShipHandle>> shipsIntersecting(WorldAabb box) {
            throw new UnsupportedOperationException("not exercised by a readiness request");
        }

        @Override
        public double maxIntersectionEdgeMetres() {
            return 256.0;
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
            throw new UnsupportedOperationException("not exercised by a readiness request");
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
            throw new UnsupportedOperationException("not exercised by a readiness request");
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not exercised by a readiness request");
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not exercised by a readiness request");
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
        }
    }
}

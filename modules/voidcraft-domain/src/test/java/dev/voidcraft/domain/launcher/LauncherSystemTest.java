package dev.voidcraft.domain.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.projectile.ProjectileRegistryResult;
import dev.voidcraft.domain.damage.ServerAutomationActors;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.launcher.LauncherResult;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link LauncherSystem#requestLaunch} (validation + synchronous resource commit) and
 * {@link LauncherSystem#resolveLaunches} (the P7 projectile spawn). Mirrors
 * {@code WeaponSystemFireTest}'s fixture idiom: real component registry, no mocks, a minimal
 * single-ship {@link ShipStatePort} test double standing in for the real Ship API.
 */
class LauncherSystemTest {

    private static final ModelVector FORWARD = new ModelVector(1, 0, 0);
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    private ComponentRegistry registry;
    private PowerAllocationSystem allocation;
    private ProjectileRegistry projectiles;
    private ShipStatePort shipState;
    private LauncherSystem launchers;
    private ServerAutomationActors automationActors;
    private ShipKey ship;
    private ShipHandle handle;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        LauncherTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        // requestLaunch reads the power a tube was served only through its committed state (Issue
        // #239); these tests register tubes already served, so the allocation here only satisfies
        // LauncherSystem's constructor, exactly like WeaponSystemFireTest's own allocation fixture.
        allocation = new PowerAllocationSystem(registry, topology);
        projectiles = new ProjectileRegistry();
        ShipFrame frame = new ShipFrame(OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
        ship = new ShipKey(1L);
        handle = new ShipHandle(ship, ShipEpoch.INITIAL);
        shipState = new FakeShipStatePort(frame);

        automationActors = new ServerAutomationActors(new ShipDirectory() {
            @Override
            public ShipResult<ShipHandle> resolve(ShipKey key) {
                return ShipResult.of(handle);
            }

            @Override
            public ShipResult<ShipLifecycleState> stateOf(ShipKey key) {
                return ShipResult.of(ShipLifecycleState.ACTIVE);
            }

            @Override
            public Set<ShipHandle> activeShips() {
                return Set.of(handle);
            }
        });
        launchers = new LauncherSystem(
                registry, allocation, projectiles, shipState, automationActors);
    }

    @Test
    @DisplayName("requestLaunch refuses a CLIENT origin")
    void requestLaunchRefusesClientOrigin() {
        ComponentRecord launcher = registerLauncher(MunitionKind.MISSILE, readyState());
        registerMagazine(launcher.key(), MunitionKind.MISSILE, new MagazineState(3, 0, MunitionKind.MISSILE));

        LauncherResult<Void> result = launchers.requestLaunch(
                LauncherCommandOrigin.CLIENT, handle, launcher.key(), Optional.of(target()), FORWARD, 1L, stamp());

        assertFalse(result.isAvailable());
    }

    @Test
    @DisplayName("requestLaunch refuses an empty magazine without committing anything")
    void requestLaunchRefusesEmptyMagazineWithoutCommitting() {
        ComponentRecord launcher = registerLauncher(MunitionKind.MISSILE, readyState());
        ComponentRecord magazine = registerMagazine(
                launcher.key(), MunitionKind.MISSILE, new MagazineState(0, 0, MunitionKind.MISSILE));

        LauncherResult<Void> result = launchers.requestLaunch(
                LauncherCommandOrigin.SERVER, handle, launcher.key(), Optional.of(target()), FORWARD, 1L, stamp());

        assertFalse(result.isAvailable());
        assertEquals(LauncherFaultCode.MAGAZINE_EMPTY, result.fault().orElseThrow().code());
        LauncherExtension launcherAfter = launcherExtensionOf(launcher.key());
        assertEquals(0, launcherAfter.state().heat());
        assertEquals(0, launcherAfter.state().cooldownRemainingTicks());
        MagazineExtension magazineAfter = magazineExtensionOf(magazine.key());
        assertEquals(0, magazineAfter.state().roundsLoaded());
    }

    @Test
    @DisplayName(
        "requestLaunch refuses a destroyed magazine even with stale nonzero rounds, without consuming anything")
    void requestLaunchRefusesDestroyedMagazineWithStaleRounds() {
        ComponentRecord launcher = registerLauncher(MunitionKind.MISSILE, readyState());
        ComponentRecord magazine = registerMagazine(
                launcher.key(), MunitionKind.MISSILE, new MagazineState(3, 0, MunitionKind.MISSILE));
        // Simulates LiveDamageHull.apply's actual behavior: destroying a component flips its
        // operatingState but passes its extension through unchanged, so a destroyed magazine's
        // MagazineState still reports its stale, pre-destruction roundsLoaded().
        registry.update(
                magazine.key(), ship, magazine.revision(), new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED, magazine.extension(), ComponentCause.DAMAGE, stamp());

        LauncherResult<Void> result = launchers.requestLaunch(
                LauncherCommandOrigin.SERVER, handle, launcher.key(), Optional.of(target()), FORWARD, 1L, stamp());

        assertFalse(result.isAvailable());
        assertEquals(LauncherFaultCode.INOPERATIVE, result.fault().orElseThrow().code());
        LauncherExtension launcherAfter = launcherExtensionOf(launcher.key());
        assertEquals(0, launcherAfter.state().heat());
        assertEquals(0, launcherAfter.state().cooldownRemainingTicks());
        MagazineExtension magazineAfter = magazineExtensionOf(magazine.key());
        assertEquals(3, magazineAfter.state().roundsLoaded(),
                "a destroyed magazine's stale round count must not be consumed");
    }

    @Test
    @DisplayName("requestLaunch refuses a guided round with no target without committing anything")
    void requestLaunchRefusesGuidedRoundWithNoTarget() {
        ComponentRecord launcher = registerLauncher(MunitionKind.MISSILE, readyState());
        ComponentRecord magazine = registerMagazine(
                launcher.key(), MunitionKind.MISSILE, new MagazineState(3, 0, MunitionKind.MISSILE));

        LauncherResult<Void> result = launchers.requestLaunch(
                LauncherCommandOrigin.SERVER, handle, launcher.key(), Optional.empty(), FORWARD, 1L, stamp());

        assertFalse(result.isAvailable());
        assertEquals(LauncherFaultCode.NO_TARGET_FOR_GUIDED_ROUND, result.fault().orElseThrow().code());
        LauncherExtension launcherAfter = launcherExtensionOf(launcher.key());
        assertEquals(0, launcherAfter.state().heat());
        assertEquals(0, launcherAfter.state().cooldownRemainingTicks());
        MagazineExtension magazineAfter = magazineExtensionOf(magazine.key());
        assertEquals(3, magazineAfter.state().roundsLoaded());
    }

    @Test
    @DisplayName("requestLaunch commits magazine and launcher state synchronously; resolveLaunches spawns the round")
    void requestLaunchCommitsSynchronouslyAndResolveLaunchesSpawns() {
        LauncherTuning tuning = LauncherTuning.missileRackDefaults();
        ComponentRecord launcher = registerLauncher(MunitionKind.MISSILE, readyState());
        ComponentRecord magazine = registerMagazine(
                launcher.key(), MunitionKind.MISSILE, new MagazineState(3, 0, MunitionKind.MISSILE));

        LauncherResult<Void> result = launchers.requestLaunch(
                LauncherCommandOrigin.SERVER, handle, launcher.key(), Optional.of(target()), FORWARD, 7L, stamp());
        assertTrue(result.isAvailable());

        LauncherExtension launcherAfter = launcherExtensionOf(launcher.key());
        assertEquals(tuning.heatPerLaunch(), launcherAfter.state().heat());
        assertEquals(tuning.cooldownTicks(), launcherAfter.state().cooldownRemainingTicks());
        MagazineExtension magazineAfter = magazineExtensionOf(magazine.key());
        assertEquals(2, magazineAfter.state().roundsLoaded());
        assertEquals(0, projectiles.size(), "nothing must be spawned until resolveLaunches runs");

        List<ProjectileRegistryResult<ProjectileState>> spawned = launchers.resolveLaunches(handle, stamp());

        assertEquals(1, spawned.size());
        assertTrue(spawned.get(0).isAvailable());
        assertEquals(1, projectiles.size());
        ProjectileState state = spawned.get(0).orElseThrow();
        assertEquals(ship, state.ownerShip());
        assertEquals(launcher.key(), state.sourceLauncher());
        assertEquals(7L, state.sequence());
        assertTrue(state.velocity().length() > 0.0, "a projectile must leave the tube already moving");
    }

    @Test
    void launchedProjectileRetainsTheResolvedPrincipalUntilImpact() {
        ComponentRecord launcher = registerLauncher(MunitionKind.MISSILE, readyState());
        registerMagazine(launcher.key(), MunitionKind.MISSILE,
                new MagazineState(3, 0, MunitionKind.MISSILE));
        DamageProvenance provenance = DamageProvenance.automation(new ActorKey(71L), ship);

        assertEquals(LauncherFaultCode.LAUNCHER_UNKNOWN,
                launchers.requestLaunchAutomation(LauncherCommandOrigin.SERVER, handle, launcher.key(),
                        Optional.of(target()), FORWARD, 7L, stamp())
                        .fault().orElseThrow().code());
        automationActors.register(handle, new ActorKey(71L));
        launchers.requestLaunchAutomation(LauncherCommandOrigin.SERVER, handle, launcher.key(),
                Optional.of(target()), FORWARD, 7L, stamp()).orElseThrow();
        ProjectileState state = launchers.resolveLaunches(handle, stamp()).get(0).orElseThrow();

        assertEquals(Optional.of(provenance), state.provenance());
        assertEquals(Optional.of(provenance), state.withMotion(
                new WorldPoint(10, 0, 0), state.velocity(), 10).provenance());
    }

    @Test
    void resolveLaunchesDiscardsRoundFromRetiredShipIncarnation() {
        ComponentRecord launcher = registerLauncher(MunitionKind.MISSILE, readyState());
        registerMagazine(launcher.key(), MunitionKind.MISSILE,
                new MagazineState(3, 0, MunitionKind.MISSILE));
        launchers.requestLaunch(LauncherCommandOrigin.SERVER, handle, launcher.key(),
                Optional.of(target()), FORWARD, 7L, stamp()).orElseThrow();
        ShipHandle successor = new ShipHandle(ship, handle.epoch().next());

        List<ProjectileRegistryResult<ProjectileState>> spawned =
                launchers.resolveLaunches(successor, stamp());

        assertTrue(spawned.isEmpty(), "a successor incarnation must not launch its predecessor's round");
        assertEquals(0, projectiles.size());
    }

    private ComponentRecord registerLauncher(MunitionKind chamberedKind, LauncherState state) {
        LauncherExtension extension = new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, chamberedKind, state);
        return registry.register(
                ship,
                LauncherTypes.LAUNCHER_MOUNT,
                new ComponentPlacement(ModelPoint.ORIGIN.containingCell(), FORWARD),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private ComponentRecord registerMagazine(ComponentKey feedsLauncher, MunitionKind loadedKind, MagazineState state) {
        MagazineExtension extension =
                new MagazineExtension(LauncherTypes.MAGAZINE, Optional.of(feedsLauncher), loadedKind, state);
        return registry.register(
                ship,
                LauncherTypes.MAGAZINE,
                new ComponentPlacement(new BlockCell(1, 0, 0), UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private LauncherExtension launcherExtensionOf(ComponentKey key) {
        ComponentRecord record = registry.get(key, ship).orElseThrow();
        return (LauncherExtension) record.extension().orElseThrow();
    }

    private MagazineExtension magazineExtensionOf(ComponentKey key) {
        ComponentRecord record = registry.get(key, ship).orElseThrow();
        return (MagazineExtension) record.extension().orElseThrow();
    }

    /** Cold, off cooldown, and served its launch power by the last allocation (Issue #239). */
    private static LauncherState readyState() {
        return new LauncherState(0, 0, ThermalAlarmLevel.NOMINAL, true);
    }

    private static TargetRef target() {
        return new TargetRef(new ShipKey(99L));
    }

    private TickStamp stamp() {
        return new TickStamp(1L);
    }

    /** A single-ship {@link ShipStatePort} test double; nothing here exercises kinematics. */
    private static final class FakeShipStatePort implements ShipStatePort {

        private final ShipFrame frame;

        FakeShipStatePort(ShipFrame frame) {
            this.frame = frame;
        }

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
            return ShipResult.of(frame);
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
            throw new UnsupportedOperationException("not needed by LauncherSystemTest");
        }
    }
}

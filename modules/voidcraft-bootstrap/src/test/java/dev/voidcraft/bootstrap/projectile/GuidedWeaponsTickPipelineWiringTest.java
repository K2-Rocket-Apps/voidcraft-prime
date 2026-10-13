package dev.voidcraft.bootstrap.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.launcher.LauncherCommandOrigin;
import dev.voidcraft.domain.launcher.LauncherSystem;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.lock.DefaultLockQualityProvider;
import dev.voidcraft.domain.pointdefense.PointDefenseEngagementOutcome;
import dev.voidcraft.domain.pointdefense.PointDefenseSystem;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileLaunchEvent;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.projectile.ProjectileRegistryResult;
import dev.voidcraft.domain.projectile.ProjectileSystem;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherResult;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Task 16 wiring, exercised behaviourally: real {@code LauncherSystem} (Task 8),
 * {@code ProjectileSystem} (Task 9), and {@code PointDefenseSystem} (Task 11) instances, composed
 * exactly the way {@code VoidcraftBootstrap.startRuntime} composes them, driven through one tick in
 * the exact phase order {@code VoidcraftBootstrap.startTick}/{@code endTick} use.
 *
 * <p><b>Why this test exists instead of a mock-call-order test on {@code VoidcraftBootstrap}
 * itself.</b> {@code VoidcraftBootstrap}'s {@code startTick}/{@code endTick} are private methods on
 * a class that constructs a real {@code MinecraftServer}-backed {@code VsShipAdapter} in {@code
 * startRuntime} — there is no seam to substitute test doubles for the composed systems and still
 * call the real bootstrap methods, unlike this brief's draft assumption. What this test instead
 * proves, against the real Task 8/9/11 collaborators over a {@code FakeShipWorld} (this codebase's
 * own established "real objects, no mocks" integration idiom — see {@code DamageEngineIntegrationTest}
 * and {@code PointDefenseSystemTest}): that the constructors this task wires actually accept the
 * dependencies {@code VoidcraftBootstrap} passes them, and that the phase order the brief specifies
 * ({@code declareDemand} -> {@code solve} -> {@code resolveLaunches} -> once-per-dimension
 * {@code tick} -> {@code engage}) is the order that makes the pipeline actually work end to end.
 */
class GuidedWeaponsTickPipelineWiringTest {

    @Test
    void launcherChainSpawnsALiveProjectileThatProjectileSystemThenAdvances() {
        Fixture fixture = fixture();
        ShipHandle handle = fixture.world().handleOf(fixture.ship());
        ShipFrame frame = fixture.world().frameOf(fixture.ship());
        TickStamp tick = fixture.world().tick();

        ComponentKey launcherKey = registerLauncher(fixture.registry(), fixture.ship(), tick);
        registerMagazine(fixture.registry(), fixture.ship(), launcherKey, tick);

        RecordingEffectHook hook = new RecordingEffectHook();
        fixture.launchers().addEffectHook(hook);

        // P3: declare demand.
        fixture.launchers().declareDemand(handle, tick);
        // A player's fire command, admitted earlier this tick (LauncherFireHandler's own job in the
        // live pipeline; this test calls LauncherSystem.requestLaunch directly, the same way
        // LauncherFireHandler.apply does).
        LauncherResult<Void> requested = fixture.launchers().requestLaunch(
                LauncherCommandOrigin.SERVER, handle, launcherKey,
                Optional.of(new TargetRef(new ShipKey(999_999L))), new ModelVector(1, 0, 0), 1L, tick);
        assertTrue(requested.isAvailable(), () -> "launch request unexpectedly refused: " + requested.fault());

        // P6: heat/cooldown solve.
        fixture.launchers().solve(handle, tick);
        // P7: resolve queued launches into a live projectile.
        List<ProjectileRegistryResult<ProjectileState>> spawned = fixture.launchers().resolveLaunches(handle, tick);
        assertEquals(1, spawned.size());
        assertTrue(spawned.get(0).isAvailable(), () -> "spawn unexpectedly refused: " + spawned.get(0).fault());
        ProjectileKey key = spawned.get(0).orElseThrow().key();

        assertEquals(1, hook.launches.size(),
                "LauncherSystem must notify its registered ProjectileEffectHook on a committed launch");
        assertEquals(frame.dimension(), hook.launches.get(0).dimension());
        assertEquals(key, hook.launches.get(0).key());

        assertEquals(1, fixture.projectileRegistry().allInDimension(frame.dimension()).size(),
                "the spawned round must be live in the same dimension the launching ship occupies");
        WorldPoint beforeTick = fixture.projectileRegistry().get(key).orElseThrow().position();

        // Once per tick, per dimension (not per ship) — the pipeline's next phase.
        fixture.projectiles().tick(frame.dimension(), tick);

        WorldPoint afterTick = fixture.projectileRegistry().get(key).orElseThrow().position();
        assertNotEquals(beforeTick, afterTick,
                "ProjectileSystem.tick must advance a live projectile's position by one motion step");
    }

    @Test
    void pointDefenseEngagementMustRunAfterProjectileSystemTickToSeeCurrentPositions() {
        Fixture fixture = fixture();
        ShipHandle handle = fixture.world().handleOf(fixture.ship());
        ShipFrame frame = fixture.world().frameOf(fixture.ship());
        TickStamp tick = fixture.world().tick();

        registerGenerator(fixture.registry(), fixture.ship(), tick);
        ComponentKey mountKey = registerPointDefenseMount(fixture.registry(), fixture.ship(), tick);
        drain(fixture.topology(), fixture.ship());

        // P3 -> P4 -> P6: give the mount real delivered power, exactly like
        // PointDefenseSystemTest.tickShip does, so engage()'s power gate is not the reason a target
        // is or is not selected — only range/arc (and, after this test's edit, tick-vs-engage
        // ordering) may decide that here.
        fixture.pointDefense().declareDemand(handle, tick);
        fixture.topology().pumpTopology();
        fixture.allocation().solve(handle, tick);
        fixture.pointDefense().solve(handle, tick);

        var mount = fixture.registry().get(mountKey, fixture.ship()).orElseThrow();
        WorldPoint mountPosition = mount.placement().toWorld(frame);
        WorldVector mountForwardWorld = mount.placement().forwardInWorld(frame);
        WorldVector direction = mountForwardWorld.scaled(1.0 / mountForwardWorld.length());

        // Placed dead ahead of the mount (angle 0, always inside its field of fire) at
        // 70m — outside PointDefenseTuning.defaults().engagementRangeMetres() (64m) — closing at
        // 10 m/tick. ProjectileMotionMath.integrate accelerates an unguided-this-tick coast by the
        // missile's own 3 m/tick^2 toward its 20 m/tick cap, so one tick closes the gap by 13m,
        // landing at 57m: inside range only after ProjectileSystem.tick has run.
        WorldPoint spawnPosition = mountPosition.plus(direction.scaled(70.0));
        WorldVector initialVelocity = direction.scaled(-10.0);
        ProjectileKey threatKey = new ProjectileKey(1L);
        // Owned by another ship: PointDefenseSystem.engage never engages a round the engaging ship
        // launched itself, so a threat that shared this ship's key would be filtered out before
        // range or arc were ever consulted and this ordering test would prove nothing.
        ProjectileState threat = new ProjectileState(
                threatKey, new ShipKey(900_001L), mountKey, ProjectileTuning.missileDefaults(), Optional.empty(),
                spawnPosition, initialVelocity, 0, LockQuality.NONE, ProjectilePhase.IN_FLIGHT, tick, 1L);
        assertTrue(fixture.projectileRegistry().spawn(frame.dimension(), threat).isAvailable());

        // Negative control: the wrong order (engage before tick) must not see this threat.
        List<PointDefenseEngagementOutcome> before = fixture.pointDefense().engage(handle, tick);
        assertEquals(1, before.size());
        assertTrue(before.get(0).engaged().isEmpty(),
                "a threat 70m out must not be engageable at a 64m range before ProjectileSystem.tick moves it");

        // The pipeline's actual, correct order: dimension-wide projectile tick, then engage.
        fixture.projectiles().tick(frame.dimension(), tick);

        List<PointDefenseEngagementOutcome> after = fixture.pointDefense().engage(handle, tick);
        assertEquals(1, after.size());
        assertTrue(after.get(0).engaged().isPresent(),
                "pointDefense().engage must run after projectiles().tick so it sees the post-tick, "
                        + "in-range position — this is Task 11's own documented ordering requirement");
        assertEquals(threatKey, after.get(0).engaged().orElseThrow());
    }

    private static ComponentKey registerLauncher(ComponentRegistry registry, ShipKey ship, TickStamp tick) {
        return registry.register(
                        ship,
                        LauncherTypes.LAUNCHER_MOUNT,
                        new ComponentPlacement(new BlockCell(2, 8, 2), new ModelVector(1, 0, 0)),
                        new ComponentHealth(10, 10),
                        ComponentOperatingState.OPERATIONAL,
                        Optional.of(new LauncherExtension(
                                LauncherTypes.LAUNCHER_MOUNT, MunitionKind.MISSILE,
                                // Served its launch power by an earlier tick's allocation (Issue
                                // #239): this test proves the phase order, not the power chain,
                                // which LauncherFireIntegrationTest drives through a breaker.
                                new LauncherState(0, 0, ThermalAlarmLevel.NOMINAL, true))),
                        ComponentCause.FIXTURE,
                        tick)
                .orElseThrow()
                .key();
    }

    private static void registerMagazine(
            ComponentRegistry registry, ShipKey ship, ComponentKey launcher, TickStamp tick) {
        registry.register(
                ship,
                LauncherTypes.MAGAZINE,
                new ComponentPlacement(new BlockCell(3, 8, 3), new ModelVector(1, 0, 0)),
                new ComponentHealth(10, 10),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new MagazineExtension(
                        LauncherTypes.MAGAZINE, Optional.of(launcher), MunitionKind.MISSILE,
                        new MagazineState(5, 0, MunitionKind.MISSILE))),
                ComponentCause.FIXTURE,
                tick);
    }

    private static ComponentKey registerPointDefenseMount(ComponentRegistry registry, ShipKey ship, TickStamp tick) {
        return registry.register(
                        ship,
                        PointDefenseTypes.MOUNT,
                        new ComponentPlacement(new BlockCell(5, 8, 5), new ModelVector(1, 0, 0)),
                        new ComponentHealth(10, 10),
                        ComponentOperatingState.OPERATIONAL,
                        Optional.of(new PointDefenseExtension(PointDefenseTypes.MOUNT, PointDefenseState.initial())),
                        ComponentCause.FIXTURE,
                        tick)
                .orElseThrow()
                .key();
    }

    /**
     * Placed at {@code (4, 8, 5)} — face-adjacent to the mount's own {@code (5, 8, 5)} — because
     * {@code PowerNetworkSystem}'s own javadoc is explicit that adjacency is face adjacency in
     * ship-local cells: two power components in touching cells link, and this test needs the mount
     * to actually receive delivered power rather than read {@code PowerConsumerShare.reason() ==
     * ISOLATED}, which is exactly what a non-adjacent placement produced the first time this test
     * was run.
     */
    private static void registerGenerator(ComponentRegistry registry, ShipKey ship, TickStamp tick) {
        registry.register(
                ship,
                PowerTypes.GENERATOR,
                new ComponentPlacement(new BlockCell(4, 8, 5), new ModelVector(0, 1, 0)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, 2000, 16, true)),
                ComponentCause.FIXTURE,
                tick);
    }

    /** Mirrors {@code PointDefenseSystemTest.drain}: pumps the topology scheduler until it settles. */
    private static void drain(PowerNetworkSystem topology, ShipKey ship) {
        for (int i = 0; i < 1_000; i++) {
            PowerPublishedView view = topology.published(ship).orElse(null);
            if (view != null && !view.dirty() && !topology.dirty(ship)) {
                return;
            }
            topology.pumpTopology();
        }
        throw new IllegalStateException("topology did not settle for " + ship);
    }

    private static Fixture fixture() {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipKey ship = world.directory().activeShips().iterator().next().ship();

        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        LauncherTypes.registerInto(types);
        PointDefenseTypes.registerInto(types);
        ComponentRegistry registry = new ComponentRegistry(types);

        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology);
        registry.addListener(topology);
        registry.addListener(allocation);

        ShieldSystem shields = new ShieldSystem(registry, Optional.empty());
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology, ShieldTuning.defaults(), ShieldFrequencyTuning.defaults(),
                Optional.empty(), Optional.empty());
        DamageEngine damage = new DamageEngine(
                world.directory(), world.state(), world.blocks(), registry, shields, shieldPower,
                ProductionMaterialCatalog.create(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()), new BoundedInvalidationQueue(32),
                Optional.empty());

        ProjectileRegistry projectileRegistry = new ProjectileRegistry();
        DefaultLockQualityProvider lockQuality =
                new DefaultLockQualityProvider(world.state(), world.directory(), 2000);
        LauncherSystem launchers = new LauncherSystem(registry, allocation, projectileRegistry, world.state());
        ProjectileSystem projectiles = new ProjectileSystem(
                projectileRegistry, lockQuality, world.state(), world.locator(), world.blocks(), damage,
                world.directory());
        PointDefenseSystem pointDefense =
                new PointDefenseSystem(registry, allocation, projectileRegistry, world.state());

        // topology/allocation (and ProjectileSystem, for retirement cleanup) need the same
        // appear-then-activate lifecycle sequence PointDefenseSystemTest.admit() manually constructs
        // for a bare ShipKey; FakeShipWorld's ship starts pre-ACTIVE with no transition ever fired
        // for it, so suspend+reload manufactures one, mirroring DamageEngineIntegrationTest's own
        // fixture idiom exactly.
        //
        // The ProjectileSystem registration below mirrors VoidcraftBootstrap.startRuntime's own; it
        // does not stand in for it. That the composition root actually makes the same call is pinned
        // separately by GuidedWeaponsBootstrapWiringTest
        // .compositionRootRegistersProjectileSystemForLifecycleCleanup — a fixture registering a
        // listener itself can never notice the composition root forgetting to, and a whole-branch
        // review found exactly that gap here.
        world.lifecycle().addLifecycleListener(topology);
        world.lifecycle().addLifecycleListener(allocation);
        world.lifecycle().addLifecycleListener(shields);
        world.lifecycle().addLifecycleListener(shieldPower);
        world.lifecycle().addLifecycleListener(damage);
        world.lifecycle().addLifecycleListener(projectiles);
        world.suspend(ship);
        world.reload(ship);

        return new Fixture(world, ship, registry, projectileRegistry, topology, allocation, launchers, projectiles,
                pointDefense);
    }

    private record Fixture(
            FakeShipWorld world,
            ShipKey ship,
            ComponentRegistry registry,
            ProjectileRegistry projectileRegistry,
            PowerNetworkSystem topology,
            PowerAllocationSystem allocation,
            LauncherSystem launchers,
            ProjectileSystem projectiles,
            PointDefenseSystem pointDefense) {
    }

    /** Records every launch event a {@code LauncherSystem} notifies it about. */
    private static final class RecordingEffectHook implements ProjectileEffectHook {
        private final List<ProjectileLaunchEvent> launches = new ArrayList<>();

        @Override
        public void onLaunch(ProjectileLaunchEvent event) {
            launches.add(event);
        }
    }
}

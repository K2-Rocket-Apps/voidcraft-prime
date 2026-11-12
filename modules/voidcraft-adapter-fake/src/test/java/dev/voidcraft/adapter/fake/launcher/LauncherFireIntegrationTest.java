package dev.voidcraft.adapter.fake.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.launcher.LauncherCommandOrigin;
import dev.voidcraft.domain.launcher.LauncherSystem;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.projectile.ProjectileRegistryResult;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.launcher.LauncherResult;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.launcher.MagazineTuning;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Production composition against the real Ship API fake: proves a launcher/magazine pair's
 * two-phase launch (P3 {@code requestLaunch} validates and commits the resource cost synchronously,
 * P7 {@code resolveLaunches} spawns the round) does what {@code LauncherSystemTest} already proves
 * in isolation, sourced from a real {@link FakeShipWorld} ship and a real {@link ProjectileRegistry}
 * instead of {@code LauncherSystemTest}'s minimal hand-rolled single-method {@code ShipStatePort}.
 *
 * <p>Mirrors {@code WeaponFireIntegrationTest}'s fixture idiom. Since Issue #239 a tube launches
 * only once an allocation has served it its launch power, so the topology and allocation are
 * subscribed to the registry and to the ship's lifecycle exactly as in that test. Most tests here
 * register a tube already served ({@link LauncherState#powered()}), because what they prove is the
 * magazine and heat bookkeeping; {@link #aTubeIsolatedByAnOpenBreakerCannotLaunchUntilItIsClosed}
 * drives the whole chain from a generator through a breaker instead.
 */
class LauncherFireIntegrationTest {

    private static final ModelVector FORWARD = new ModelVector(1, 0, 0);
    private static final ModelVector UP = new ModelVector(0, 1, 0);

    @Test
    void requestLaunchCommitsAmmoAndHeatThenResolveLaunchesSpawnsARealProjectile() {
        Fixture fixture = fixture();
        ComponentRecord launcher = fixture.registerLauncher(MunitionKind.MISSILE);
        ComponentRecord magazine = fixture.registerMagazine(launcher.key(), 3);
        LauncherTuning tuning = LauncherTuning.missileRackDefaults();

        LauncherResult<Void> result = fixture.requestLaunch(launcher.key(), Optional.of(fixture.target()), 1L);

        assertTrue(result.isAvailable(), () -> "launch should have been accepted: " + result);
        LauncherExtension launcherAfter = fixture.launcherExtensionOf(launcher.key());
        assertEquals(tuning.heatPerLaunch(), launcherAfter.state().heat(),
                "a committed launch must advance the launcher's heat");
        assertEquals(tuning.cooldownTicks(), launcherAfter.state().cooldownRemainingTicks(),
                "a committed launch must start the launcher's cooldown");
        MagazineExtension magazineAfter = fixture.magazineExtensionOf(magazine.key());
        assertEquals(2, magazineAfter.state().roundsLoaded(), "one round must be consumed synchronously");
        assertEquals(0, fixture.projectiles.size(), "nothing is spawned until resolveLaunches runs");

        List<ProjectileRegistryResult<ProjectileState>> spawned = fixture.resolveLaunches();

        assertEquals(1, spawned.size());
        assertTrue(spawned.get(0).isAvailable());
        assertEquals(1, fixture.projectiles.size(), "a real ProjectileState must now live in the real registry");
        ProjectileState state = spawned.get(0).orElseThrow();
        assertEquals(fixture.ship, state.ownerShip());
        assertEquals(launcher.key(), state.sourceLauncher());
        assertEquals(1L, state.sequence());
        assertTrue(fixture.projectiles.get(state.key()).isAvailable(),
                "the spawned round must be independently retrievable from the real registry by its own key");
    }

    /**
     * Duplicate/replay protection judgment call (see this task's report for the full reasoning):
     * {@link LauncherSystem} itself carries no sequence-tracking or replay watermark of its own —
     * that mechanism lives one layer up, in {@code StationCommandBus}'s per-ship replay watermark,
     * which this fixture does not exercise (it drives {@link LauncherSystem} directly, exactly as
     * {@code LauncherSystemTest} and {@code WeaponFireIntegrationTest} both already do for their own
     * systems). What this test proves instead is the mechanism {@link LauncherSystem} actually has
     * for refusing a same-tick repeat of the same command without double-spending ammunition: the
     * cooldown gate {@link dev.voidcraft.model.launcher.LauncherPowerHeatMath#launch} enforces,
     * exactly mirroring how {@code WeaponFireIntegrationTest
     * .weaponOnCooldownRefusesASecondImmediateFire} proves the identical property for {@code
     * WeaponSystem}. A second {@code requestLaunch} call for the same launcher, same tick, with a
     * different (higher) sequence number — as a real replayed-then-resubmitted command would carry
     * once past the bus's own watermark, or as an attacker resubmitting with a fresh sequence would —
     * is refused ON_COOLDOWN and the magazine is not touched again.
     */
    @Test
    void aSecondImmediateLaunchRequestIsRefusedByCooldownWithoutDoubleSpendingAmmo() {
        Fixture fixture = fixture();
        ComponentRecord launcher = fixture.registerLauncher(MunitionKind.MISSILE);
        ComponentRecord magazine = fixture.registerMagazine(launcher.key(), 3);
        fixture.requestLaunch(launcher.key(), Optional.of(fixture.target()), 1L).orElseThrow();
        MagazineExtension afterFirst = fixture.magazineExtensionOf(magazine.key());
        assertEquals(2, afterFirst.state().roundsLoaded());

        LauncherResult<Void> secondAttempt = fixture.requestLaunch(launcher.key(), Optional.of(fixture.target()), 2L);

        assertFalse(secondAttempt.isAvailable(), "a same-tick repeat must be refused");
        assertEquals(LauncherFaultCode.ON_COOLDOWN, secondAttempt.fault().orElseThrow().code());
        MagazineExtension afterSecond = fixture.magazineExtensionOf(magazine.key());
        assertEquals(2, afterSecond.state().roundsLoaded(),
                "the refused repeat must not consume a second round");
    }

    @Test
    void aValidationFailureOutOfArcLeavesTheMagazineUntouched() {
        Fixture fixture = fixture();
        ComponentRecord launcher = fixture.registerLauncher(MunitionKind.MISSILE);
        ComponentRecord magazine = fixture.registerMagazine(launcher.key(), 3);
        // missileRackDefaults tolerates 5 degrees; straight up is 90 degrees off the mount's
        // registered forward axis (FORWARD = +X), so this must fail on arc before touching ammo.
        LauncherResult<Void> result = fixture.requestLaunch(launcher.key(), UP, Optional.of(fixture.target()), 3L);

        assertFalse(result.isAvailable());
        assertEquals(LauncherFaultCode.OUT_OF_ARC, result.fault().orElseThrow().code());
        MagazineExtension magazineAfter = fixture.magazineExtensionOf(magazine.key());
        assertEquals(3, magazineAfter.state().roundsLoaded(),
                "a mid-validation refusal must not consume a round");
        LauncherExtension launcherAfter = fixture.launcherExtensionOf(launcher.key());
        assertEquals(0, launcherAfter.state().heat(), "a mid-validation refusal must not spend heat");
        assertEquals(0, launcherAfter.state().cooldownRemainingTicks());
    }

    /**
     * Ammunition is not one-way: an emptied magazine racks a round back over exactly
     * {@code MagazineTuning.reloadTicksPerRound()} ticks of the same P6 {@code solve} pass that
     * already advances launcher heat and cooldown.
     *
     * <p>This closes a whole-branch review finding: {@code MagazineState.tickReload} existed, was
     * unit-tested, and had its zero-boundary behaviour reasoned about in ADR-0036 Decision 6 — but
     * nothing in production ever called it, so a torpedo magazine yielded exactly its capacity in
     * rounds for the ship's entire lifetime and half of the issue's own "ammunition" acceptance
     * criterion was unreachable.
     */
    @Test
    void anEmptiedMagazineRacksARoundBackAfterItsFullReloadInterval() {
        Fixture fixture = fixture();
        ComponentRecord launcher = fixture.registerLauncher(MunitionKind.MISSILE);
        ComponentRecord magazine = fixture.registerMagazine(launcher.key(), 0);
        int reloadTicks = MagazineTuning.missileMagazineDefaults().reloadTicksPerRound();

        for (int tick = 1; tick < reloadTicks; tick++) {
            fixture.solve();
        }
        assertEquals(0, fixture.magazineExtensionOf(magazine.key()).state().roundsLoaded(),
                "a round must not appear before the full reload interval has elapsed");
        assertEquals(1, fixture.magazineExtensionOf(magazine.key()).state().reloadTicksRemaining(),
                "the countdown must be one tick from completing");

        fixture.solve();

        assertEquals(1, fixture.magazineExtensionOf(magazine.key()).state().roundsLoaded(),
                "the " + reloadTicks + "th solve must restore exactly one round");
    }

    @Test
    void aMagazineAtCapacityIsLeftAloneRatherThanChurnedEveryTick() {
        Fixture fixture = fixture();
        ComponentRecord launcher = fixture.registerLauncher(MunitionKind.MISSILE);
        int capacity = MagazineTuning.missileMagazineDefaults().capacity();
        ComponentRecord magazine = fixture.registerMagazine(launcher.key(), capacity);
        ComponentRevision revisionBefore =
                fixture.registry.get(magazine.key(), fixture.ship).orElseThrow().revision();

        for (int tick = 0; tick < 10; tick++) {
            fixture.solve();
        }

        assertEquals(capacity, fixture.magazineExtensionOf(magazine.key()).state().roundsLoaded(),
                "a full magazine must not exceed its capacity");
        assertEquals(revisionBefore, fixture.registry.get(magazine.key(), fixture.ship).orElseThrow().revision(),
                "an idle, full magazine must not be rewritten every tick — that would churn the "
                        + "component registry and its persistence dirty set for no state change");
    }

    @Test
    void aRoundSpentOnALaunchIsRackedBackByTheSameSolvePass() {
        Fixture fixture = fixture();
        ComponentRecord launcher = fixture.registerLauncher(MunitionKind.MISSILE);
        ComponentRecord magazine = fixture.registerMagazine(launcher.key(), 3);
        fixture.requestLaunch(launcher.key(), Optional.of(fixture.target()), 1L).orElseThrow();
        assertEquals(2, fixture.magazineExtensionOf(magazine.key()).state().roundsLoaded());

        for (int tick = 0; tick < MagazineTuning.missileMagazineDefaults().reloadTicksPerRound(); tick++) {
            fixture.solve();
        }

        assertEquals(3, fixture.magazineExtensionOf(magazine.key()).state().roundsLoaded(),
                "the round the launch consumed must come back after one full reload interval");
    }

    /**
     * Issue #239: a tube cut off from its generator by an open breaker is served nothing and is
     * refused {@link LauncherFaultCode#UNPOWERED}, with nothing spent; closing the breaker serves it
     * again and the same tube launches.
     */
    @Test
    void aTubeIsolatedByAnOpenBreakerCannotLaunchUntilItIsClosed() {
        Fixture fixture = fixture();
        LauncherTuning tuning = LauncherTuning.missileRackDefaults();
        // generator - breaker - conduit - tube, in a line along -Z; the tube touches only the conduit.
        fixture.registerPower(PowerTypes.GENERATOR, new BlockCell(-10, 8, 3), tuning.launchPowerWatts() * 4);
        ComponentRecord breaker = fixture.registerPower(PowerTypes.BREAKER, new BlockCell(-10, 8, 2), 0);
        fixture.registerPower(PowerTypes.CONDUIT, new BlockCell(-10, 8, 1), 0);
        ComponentRecord launcher = fixture.registerLauncher(
                MunitionKind.MISSILE, new BlockCell(-10, 8, 0), LauncherState.initial());
        ComponentRecord magazine = fixture.registerMagazine(launcher.key(), 3);

        LauncherResult<Void> fresh = fixture.requestLaunch(launcher.key(), Optional.of(fixture.target()), 1L);
        assertEquals(LauncherFaultCode.UNPOWERED, fresh.fault().orElseThrow().code(),
                "a tube no allocation has served yet does not launch");

        fixture.topology.setBreaker(fixture.handle(), breaker.key(), false, fixture.world.tick()).orElseThrow();
        for (int tick = 0; tick < 4; tick++) {
            fixture.tick();
        }
        assertFalse(fixture.launcherExtensionOf(launcher.key()).state().powered());
        LauncherResult<Void> isolated = fixture.requestLaunch(launcher.key(), Optional.of(fixture.target()), 2L);
        assertFalse(isolated.isAvailable(), "an isolated tube must not launch");
        assertEquals(LauncherFaultCode.UNPOWERED, isolated.fault().orElseThrow().code());
        assertEquals(3, fixture.magazineExtensionOf(magazine.key()).state().roundsLoaded(),
                "a refused launch spends no round");
        assertEquals(0, fixture.launcherExtensionOf(launcher.key()).state().heat(), "and no heat");

        fixture.topology.setBreaker(fixture.handle(), breaker.key(), true, fixture.world.tick()).orElseThrow();
        for (int tick = 0; tick < 4; tick++) {
            fixture.tick();
        }
        assertTrue(fixture.launcherExtensionOf(launcher.key()).state().powered(),
                "closing the breaker serves the tube its launch power again");
        LauncherResult<Void> restored = fixture.requestLaunch(launcher.key(), Optional.of(fixture.target()), 3L);
        assertTrue(restored.isAvailable(), () -> "the repowered tube launches: " + restored);
        assertEquals(2, fixture.magazineExtensionOf(magazine.key()).state().roundsLoaded());
    }

    private static Fixture fixture() {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipKey ship = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        LauncherTypes.registerInto(types);
        PowerTypes.registerInto(types);
        ComponentRegistry registry = new ComponentRegistry(types);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology);
        ProjectileRegistry projectiles = new ProjectileRegistry();
        LauncherSystem launchers = new LauncherSystem(registry, allocation, projectiles, world.state());
        registry.addListener(topology);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(topology);
        world.lifecycle().addLifecycleListener(allocation);
        world.suspend(ship);
        world.reload(ship);
        return new Fixture(world, ship, registry, topology, allocation, projectiles, launchers);
    }

    private record Fixture(
            FakeShipWorld world,
            ShipKey ship,
            ComponentRegistry registry,
            PowerNetworkSystem topology,
            PowerAllocationSystem allocation,
            ProjectileRegistry projectiles,
            LauncherSystem launchers) {

        ShipHandle handle() {
            return world.handleOf(ship);
        }

        TargetRef target() {
            return new TargetRef(new ShipKey(99L));
        }

        /** A cold tube off cooldown that the last allocation served its launch power. */
        ComponentRecord registerLauncher(MunitionKind chamberedKind) {
            return registerLauncher(chamberedKind, new BlockCell(-10, 8, 0),
                    new LauncherState(0, 0, ThermalAlarmLevel.NOMINAL, true));
        }

        ComponentRecord registerLauncher(MunitionKind chamberedKind, BlockCell cell, LauncherState state) {
            LauncherExtension extension = new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, chamberedKind, state);
            return registry.register(
                    ship,
                    LauncherTypes.LAUNCHER_MOUNT,
                    new ComponentPlacement(cell, FORWARD),
                    new ComponentHealth(100, 100),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.of(extension),
                    ComponentCause.FIXTURE,
                    world.tick()).orElseThrow();
        }

        ComponentRecord registerPower(ComponentTypeId type, BlockCell cell, int declaredWatts) {
            return registry.register(
                    ship,
                    type,
                    new ComponentPlacement(cell, UP),
                    new ComponentHealth(100, 100),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.of(new PowerLinkExtension(type, declaredWatts, 1_024, true)),
                    ComponentCause.FIXTURE,
                    world.tick()).orElseThrow();
        }

        /** One tick of the power chain as the tick driver runs it: P3 demand, P5 allocation, P6 solve. */
        void tick() {
            TickStamp stamp = world.tick();
            launchers.declareDemand(handle(), stamp);
            topology.pumpTopology();
            allocation.solve(handle(), stamp);
            launchers.solve(handle(), stamp);
        }

        ComponentRecord registerMagazine(ComponentKey feedsLauncher, int rounds) {
            MagazineExtension extension = new MagazineExtension(
                    LauncherTypes.MAGAZINE, Optional.of(feedsLauncher), MunitionKind.MISSILE,
                    new MagazineState(rounds, 0, MunitionKind.MISSILE));
            return registry.register(
                    ship,
                    LauncherTypes.MAGAZINE,
                    new ComponentPlacement(new BlockCell(-10, 7, 0), UP),
                    new ComponentHealth(100, 100),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.of(extension),
                    ComponentCause.FIXTURE,
                    world.tick()).orElseThrow();
        }

        LauncherExtension launcherExtensionOf(ComponentKey key) {
            return (LauncherExtension) registry.get(key, ship).orElseThrow().extension().orElseThrow();
        }

        MagazineExtension magazineExtensionOf(ComponentKey key) {
            return (MagazineExtension) registry.get(key, ship).orElseThrow().extension().orElseThrow();
        }

        LauncherResult<Void> requestLaunch(ComponentKey launcher, Optional<TargetRef> target, long sequence) {
            return requestLaunch(launcher, FORWARD, target, sequence);
        }

        LauncherResult<Void> requestLaunch(
                ComponentKey launcher, ModelVector aim, Optional<TargetRef> target, long sequence) {
            return launchers.requestLaunch(
                    LauncherCommandOrigin.SERVER, handle(), launcher, target, aim, sequence, world.tick());
        }

        List<ProjectileRegistryResult<ProjectileState>> resolveLaunches() {
            return launchers.resolveLaunches(handle(), world.tick());
        }

        /** One P6 pass: launcher heat/cooldown and magazine reload, exactly as the tick driver runs it. */
        void solve() {
            launchers.solve(handle(), world.tick());
        }
    }
}

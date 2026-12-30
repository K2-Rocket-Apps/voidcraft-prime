package dev.voidcraft.domain.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.iff.ActorTeams;
import dev.voidcraft.domain.iff.IffAssessor;
import dev.voidcraft.domain.iff.IffTuning;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.lock.LockQualityProvider;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ewar.DecoyIdentity;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.projectile.GuidanceMode;
import dev.voidcraft.model.projectile.ProjectileAim;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.projectile.PropulsionSpec;
import dev.voidcraft.model.projectile.WarheadSpec;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link ProjectileSystem#tick} (guidance, motion, range, collision/detonation) and
 * {@link ProjectileSystem#onLifecycleTransition} in isolation against minimal fakes, mirroring how
 * {@code WeaponSystemFireTest} tests {@code WeaponSystem}: a real {@link DamageEngine} wired to a
 * real (but tiny) {@link ShieldSystem}/{@link ShieldPowerSystem}, since {@code DamageEngine} is a
 * concrete class rather than an interface, plus one small hand-rolled {@link ProjectileTestWorld}
 * standing in for the whole Ship API.
 */
class ProjectileSystemTest {

    private static final DimensionKey OVERWORLD = ProjectileTestWorld.OVERWORLD;
    private static final ShipKey OWNER_SHIP = new ShipKey(1L);
    private static final ShipKey TARGET_SHIP = new ShipKey(2L);
    private static final LockQualityProvider ALWAYS_FULL_QUALITY =
            (observer, target, tick) -> LockQualityView.of(target, LockQuality.FULL, tick);

    private ShieldSystem shields;
    private DamageEngine damage;
    private ProjectileTestWorld world;
    private ProjectileRegistry projectiles;
    private ProjectileSystem system;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        ComponentRegistry registry = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        shields = new ShieldSystem(registry, Optional.empty());
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());

        world = new ProjectileTestWorld();
        world.registerShip(OWNER_SHIP, new WorldPoint(-1000, 0, 0), WorldVector.ZERO);

        damage = new DamageEngine(
                world, world, world, registry, shields, shieldPower,
                new MaterialCatalog(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()),
                new BoundedInvalidationQueue(64), Optional.empty());

        projectiles = new ProjectileRegistry();
    }

    @Test
    @DisplayName("a guided round against a stationary target connects and submits exactly one DamageRequest")
    void staticTargetConnectsAndSubmitsExactlyOneDamageRequest() {
        world.registerShip(TARGET_SHIP, new WorldPoint(300, 0, 0), WorldVector.ZERO);
        world.makeSolid(TARGET_SHIP);
        newSystem(ALWAYS_FULL_QUALITY);
        spawn(torpedo(1L, Optional.of(new TargetRef(TARGET_SHIP)), WorldPoint.ORIGIN, WorldVector.ZERO));

        List<DamageResult<QueuedDamage>> submitted = new ArrayList<>();
        for (long tick = 1; tick <= 70; tick++) {
            submitted.addAll(tickAll(new TickStamp(tick)));
        }

        assertEquals(1, submitted.size(), "exactly one detonation should have occurred");
        assertTrue(submitted.get(0).isAvailable(), "a well-formed request against a bound frame must queue");
        assertEquals(dev.voidcraft.model.shield.ShieldHitSource.TORPEDO,
                submitted.get(0).orElseThrow().request().shieldSource(), "a torpedo names itself to the shield");
        assertFalse(projectiles.get(new ProjectileKey(1L)).isAvailable(), "a detonated round is removed");
    }

    @Test
    @DisplayName("a round that strikes another hull marks its launcher hostile to that hull's crew (Issue #224)")
    void aDetonationOnAnotherHullIsAnAttackIffRemembers() {
        IffAssessor iff = new IffAssessor(new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT),
                new LockRegistry(LockTuning.DEFAULT), new TargetDesignationRegistry(), ActorTeams.NONE,
                IffTuning.DEFAULTS);
        damage.addSubmitObserver(iff);
        world.registerShip(TARGET_SHIP, new WorldPoint(300, 0, 0), WorldVector.ZERO);
        world.makeSolid(TARGET_SHIP);
        newSystem(ALWAYS_FULL_QUALITY);
        ProjectileState round =
                torpedo(1L, Optional.of(new TargetRef(TARGET_SHIP)), WorldPoint.ORIGIN, WorldVector.ZERO);
        spawn(new ProjectileState(round.key(), round.ownerShip(), round.sourceLauncher(), round.tuning(),
                round.target(), round.position(), round.velocity(), round.travelledMetres(), round.lastQuality(),
                round.phase(), round.spawnedAt(), round.sequence(),
                Optional.of(DamageProvenance.automation(new ActorKey(7L), OWNER_SHIP))));

        List<DamageResult<QueuedDamage>> submitted = new ArrayList<>();
        long tick = 1;
        for (; tick <= 70 && submitted.isEmpty(); tick++) {
            submitted.addAll(tickAll(new TickStamp(tick)));
        }

        assertEquals(1, submitted.size());
        assertTrue(submitted.get(0).isAvailable());
        iff.refresh(new TickStamp(tick));
        assertEquals(IffRelation.HOSTILE, iff.assess(OWNER_SHIP, TARGET_SHIP), "the struck crew knows who fired");
        assertEquals(IffRelation.NEUTRAL, iff.assess(TARGET_SHIP, OWNER_SHIP), "the target did not fire back");
        assertEquals(1, iff.rememberedAttacks());
    }

    @Test
    @DisplayName("guidance toward a moving target converges on the target's current bearing better than an "
            + "unguided control")
    void movingTargetGuidanceOutperformsUnguidedControl() {
        // Deliberately far away relative to how far either round can close within the measured
        // window (missile top speed 20 m/tick, 12 ticks): this keeps the scenario in "still
        // closing" territory throughout, rather than letting a fast guided round fly past the
        // target's x-coordinate partway through, which would make a naive "angle to the target's
        // current position" metric swing back out for reasons that have nothing to do with how
        // well guidance is working.
        WorldPoint targetStart = new WorldPoint(300, 300, 0);
        WorldVector targetVelocity = new WorldVector(0, -1, 0);
        world.registerShip(TARGET_SHIP, targetStart, targetVelocity);

        ProjectileTuning guided = ProjectileTuning.missileDefaults();
        ProjectileTuning unguided = new ProjectileTuning(guided.propulsion(), guided.warhead(), GuidanceMode.UNGUIDED);
        newSystem(ALWAYS_FULL_QUALITY);
        WorldVector initialVelocity = new WorldVector(10, 0, 0);
        spawn(new ProjectileState(
                new ProjectileKey(1L), OWNER_SHIP, new ComponentKey(1L), guided,
                Optional.of(new TargetRef(TARGET_SHIP)), WorldPoint.ORIGIN, initialVelocity, 0,
                LockQuality.NONE, ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L));
        spawn(new ProjectileState(
                new ProjectileKey(2L), OWNER_SHIP, new ComponentKey(1L), unguided,
                Optional.empty(), WorldPoint.ORIGIN, initialVelocity, 0,
                LockQuality.NONE, ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L));

        double guidedErrorEarly = 0;
        double guidedErrorFinal = 0;
        double controlErrorFinal = 0;
        for (long tick = 1; tick <= 12; tick++) {
            WorldPoint trueTargetPosition = targetStart.plus(targetVelocity.scaled(tick));
            world.moveShip(TARGET_SHIP, trueTargetPosition);
            tickAll(new TickStamp(tick));
            ProjectileState guidedState = projectiles.get(new ProjectileKey(1L)).orElseThrow();
            ProjectileState controlState = projectiles.get(new ProjectileKey(2L)).orElseThrow();
            if (tick == 2) {
                guidedErrorEarly = headingErrorDegrees(guidedState, trueTargetPosition);
            }
            if (tick == 12) {
                guidedErrorFinal = headingErrorDegrees(guidedState, trueTargetPosition);
                controlErrorFinal = headingErrorDegrees(controlState, trueTargetPosition);
            }
        }

        assertTrue(guidedErrorFinal < guidedErrorEarly,
                "guided heading error should trend down as it tracks the target: early=" + guidedErrorEarly
                        + " final=" + guidedErrorFinal);
        assertTrue(guidedErrorFinal < controlErrorFinal,
                "a guided round should end up better aimed than an unguided control: guided=" + guidedErrorFinal
                        + " control=" + controlErrorFinal);
    }

    @Test
    @DisplayName("lead prediction converts the lead-tick count to seconds before scaling the target's "
            + "per-second velocity")
    void leadPredictionConvertsTicksToSecondsBeforeScalingVelocity() {
        // A fast (100 m/s) target makes the tick-vs-second unit error impossible to miss: the
        // buggy formula (scaling a per-second velocity directly by a raw tick count) overshoots by
        // 20x (the server's ticks-per-second rate), landing on a guidance point 42 degrees away
        // from the correct one for these numbers - nowhere near close enough to pass a tight
        // tolerance by accident. An exaggerated propulsion (huge turn rate and acceleration) makes
        // the round's resulting heading, after exactly one tick, equal to the guidance direction
        // essentially exactly, so this test isolates the guidance-point arithmetic itself rather
        // than also depending on turn-rate-limited convergence over several ticks.
        WorldPoint targetPosition = new WorldPoint(1000, 0, 0);
        WorldVector targetVelocity = new WorldVector(0, 100, 0);
        world.registerShip(TARGET_SHIP, targetPosition, targetVelocity);

        ProjectileTuning exaggerated = new ProjectileTuning(
                new PropulsionSpec(100, 100, 1_000_000_000, 100_000),
                WarheadSpec.missileDefaults(), GuidanceMode.LOCK_FOLLOWING);
        newSystem(ALWAYS_FULL_QUALITY);
        spawn(new ProjectileState(
                new ProjectileKey(1L), OWNER_SHIP, new ComponentKey(1L), exaggerated,
                Optional.of(new TargetRef(TARGET_SHIP)), WorldPoint.ORIGIN, new WorldVector(1, 0, 0), 0,
                LockQuality.NONE, ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L));

        tickAll(new TickStamp(1L));

        // Independently recomputed here (not by calling the production method) using the exact
        // algorithm this task's brief specifies: leadTicks = distance / maxSpeed, clamped to 40,
        // then converted to seconds at the server's 20 TPS before scaling the per-second velocity.
        double distance = WorldPoint.ORIGIN.distanceTo(targetPosition);
        double maxSpeedMetresPerTick = 100.0;
        double leadTicks = Math.min(40.0, distance / maxSpeedMetresPerTick);
        double leadSeconds = leadTicks / 20.0;
        WorldPoint correctGuidancePoint = targetPosition.plus(targetVelocity.scaled(leadSeconds));
        WorldVector correctDirection = normalize(correctGuidancePoint.minus(WorldPoint.ORIGIN));
        // What the pre-fix bug would have aimed at instead, for contrast: scaling the per-second
        // velocity directly by the raw (un-converted) tick count.
        WorldPoint buggyGuidancePoint = targetPosition.plus(targetVelocity.scaled(leadTicks));
        WorldVector buggyDirection = normalize(buggyGuidancePoint.minus(WorldPoint.ORIGIN));
        double separationDegrees = Math.toDegrees(Math.acos(
                Math.max(-1.0, Math.min(1.0, correctDirection.dot(buggyDirection)))));
        assertTrue(separationDegrees > 10.0,
                "the correct and buggy directions must be clearly distinguishable in this scenario, "
                        + "separation=" + separationDegrees + " degrees");

        WorldVector actualDirection = unitVelocity(projectiles.get(new ProjectileKey(1L)).orElseThrow());

        assertEquals(correctDirection.x(), actualDirection.x(), 1e-6);
        assertEquals(correctDirection.y(), actualDirection.y(), 1e-6);
        assertEquals(correctDirection.z(), actualDirection.z(), 1e-6);
    }

    @Test
    @DisplayName("once lock quality drops to NONE, heading freezes even though the target keeps moving")
    void guidanceLossFreezesHeadingDespiteContinuedTargetMotion() {
        WorldPoint targetStart = new WorldPoint(200, 0, 0);
        WorldVector targetVelocity = new WorldVector(0, 10, 0);
        world.registerShip(TARGET_SHIP, targetStart, targetVelocity);
        ThresholdLockQualityProvider lockQuality = new ThresholdLockQualityProvider(5L);
        newSystem(lockQuality);
        spawn(missile(1L, Optional.of(new TargetRef(TARGET_SHIP)), WorldPoint.ORIGIN, new WorldVector(10, 0, 0)));

        for (long tick = 1; tick <= 5; tick++) {
            world.moveShip(TARGET_SHIP, targetStart.plus(targetVelocity.scaled(tick)));
            tickAll(new TickStamp(tick));
        }
        WorldVector directionAtLossStart = unitVelocity(projectiles.get(new ProjectileKey(1L)).orElseThrow());
        double turnedSoFarDot = new WorldVector(1, 0, 0).dot(directionAtLossStart);
        assertTrue(turnedSoFarDot < 0.999,
                "guidance should have visibly turned the round while quality was full, dot=" + turnedSoFarDot);

        for (long tick = 6; tick <= 15; tick++) {
            world.moveShip(TARGET_SHIP, targetStart.plus(targetVelocity.scaled(tick)));
            tickAll(new TickStamp(tick));
        }
        WorldVector directionAfterLoss = unitVelocity(projectiles.get(new ProjectileKey(1L)).orElseThrow());

        assertEquals(directionAtLossStart.x(), directionAfterLoss.x(), 1e-9);
        assertEquals(directionAtLossStart.y(), directionAfterLoss.y(), 1e-9);
        assertEquals(directionAtLossStart.z(), directionAfterLoss.z(), 1e-9);
    }

    @Test
    @DisplayName("a tiny max range self-destructs with zero DamageRequests submitted")
    void rangeExceededSelfDestructsWithNoDamage() {
        ProjectileTuning tinyRange = new ProjectileTuning(
                new PropulsionSpec(5, 5, 9000, 10), WarheadSpec.missileDefaults(), GuidanceMode.UNGUIDED);
        newSystem(ALWAYS_FULL_QUALITY);
        spawn(new ProjectileState(
                new ProjectileKey(1L), OWNER_SHIP, new ComponentKey(1L), tinyRange, Optional.empty(),
                WorldPoint.ORIGIN, new WorldVector(5, 0, 0), 0, LockQuality.NONE, ProjectilePhase.IN_FLIGHT,
                new TickStamp(0L), 1L));

        List<DamageResult<QueuedDamage>> submitted = new ArrayList<>();
        for (long tick = 1; tick <= 5; tick++) {
            submitted.addAll(tickAll(new TickStamp(tick)));
        }

        assertTrue(submitted.isEmpty(), "a self-destructed round must not submit damage");
        assertFalse(projectiles.get(new ProjectileKey(1L)).isAvailable(), "an out-of-range round is removed");
    }

    @Test
    @DisplayName("a proximity-fused round detonates once within radius, without needing an exact contact hit")
    void proximityFuseDetonatesOnceWithinRadiusEvenWithoutContact() {
        // Placed far enough away that the round is still armed (armDelayTicks=5) well before it
        // ever comes within the missile's 4 m proximity radius, so the two gates (arming, then
        // proximity) are exercised in the realistic order rather than both being trivially true
        // from tick one.
        world.registerShip(TARGET_SHIP, new WorldPoint(60, 0, 0), WorldVector.ZERO);
        world.makeSolid(TARGET_SHIP);
        // Shrinks the fixture's "hull" to a single cell the round's straight-line approach never
        // lands on exactly (it steps 3, 9, 18, 30, 45, 63, ... past x=60), so a detonation here can
        // only be explained by the proximity-radius check, not by an incidental contact hit.
        world.setSolidHalfExtentCells(0);
        newSystem(ALWAYS_FULL_QUALITY);
        spawn(missile(1L, Optional.of(new TargetRef(TARGET_SHIP)), WorldPoint.ORIGIN, WorldVector.ZERO));

        List<DamageResult<QueuedDamage>> submittedBeforeClose = new ArrayList<>();
        for (long tick = 1; tick <= 5; tick++) {
            submittedBeforeClose.addAll(tickAll(new TickStamp(tick)));
        }
        assertTrue(submittedBeforeClose.isEmpty(), "the round should not yet be within proximity range");
        assertTrue(projectiles.get(new ProjectileKey(1L)).isAvailable(), "the round should still be closing in");

        List<DamageResult<QueuedDamage>> submittedOnceClose = tickAll(new TickStamp(6L));

        assertEquals(1, submittedOnceClose.size(),
                "the round should detonate on proximity once within radius and armed");
        assertTrue(submittedOnceClose.get(0).isAvailable());
        assertFalse(projectiles.get(new ProjectileKey(1L)).isAvailable(), "a detonated round is removed");
    }

    @Test
    @DisplayName("retiring the targeted ship does not crash the next tick; the round keeps coasting")
    void targetShipRetirementDoesNotCrashAndRoundKeepsCoasting() {
        WorldPoint targetStart = new WorldPoint(300, 0, 0);
        WorldVector targetVelocity = new WorldVector(0, 5, 0);
        world.registerShip(TARGET_SHIP, targetStart, targetVelocity);
        newSystem(ALWAYS_FULL_QUALITY);
        spawn(missile(1L, Optional.of(new TargetRef(TARGET_SHIP)), WorldPoint.ORIGIN, new WorldVector(10, 0, 0)));

        for (long tick = 1; tick <= 3; tick++) {
            world.moveShip(TARGET_SHIP, targetStart.plus(targetVelocity.scaled(tick)));
            tickAll(new TickStamp(tick));
        }
        WorldVector directionAtRetirement = unitVelocity(projectiles.get(new ProjectileKey(1L)).orElseThrow());

        ShipHandle activeHandle = new ShipHandle(TARGET_SHIP, ShipEpoch.INITIAL);
        ShipHandle retiredHandle = new ShipHandle(TARGET_SHIP, activeHandle.epoch().next());
        world.retire(TARGET_SHIP);
        system.onLifecycleTransition(new ShipLifecycleTransition(
                activeHandle, retiredHandle, ShipLifecycleState.ACTIVE, ShipLifecycleState.RETIRED,
                LifecycleReason.FATAL_ERROR, new TickStamp(3L)));

        for (long tick = 4; tick <= 8; tick++) {
            tickAll(new TickStamp(tick));
        }

        ProjectileRegistryResult<ProjectileState> after = projectiles.get(new ProjectileKey(1L));
        assertTrue(after.isAvailable(), "the round is an independent object and must still be simulated");
        WorldVector directionAfterRetirement = unitVelocity(after.orElseThrow());
        assertEquals(directionAtRetirement.x(), directionAfterRetirement.x(), 1e-9);
        assertEquals(directionAtRetirement.y(), directionAfterRetirement.y(), 1e-9);
        assertEquals(directionAtRetirement.z(), directionAfterRetirement.z(), 1e-9);
    }

    @Test
    @DisplayName("onSnapshot fires on the bounded cadence, not every tick")
    void snapshotFiresOnBoundedCadenceNotEveryTick() {
        newSystem(ALWAYS_FULL_QUALITY);
        RecordingEffectHook hook = new RecordingEffectHook();
        system.addEffectHook(hook);
        spawn(torpedo(1L, Optional.empty(), WorldPoint.ORIGIN, WorldVector.ZERO));

        long totalTicks = ProjectileSystem.SNAPSHOT_INTERVAL_TICKS * 3;
        long expectedSnapshots = 0;
        for (long tick = 1; tick <= totalTicks; tick++) {
            tickAll(new TickStamp(tick));
            // The cadence is phase-offset by the projectile's own key, so the expected ticks for
            // round #1 are those where (tick + 1) is a multiple of the interval, not the ticks that
            // are multiples of it themselves.
            if (Math.floorMod(tick + 1L, ProjectileSystem.SNAPSHOT_INTERVAL_TICKS) == 0) {
                expectedSnapshots++;
            }
        }

        assertEquals(expectedSnapshots, hook.snapshots.size(),
                "onSnapshot must fire exactly once every SNAPSHOT_INTERVAL_TICKS ticks, no more and no less");
        assertTrue(hook.snapshots.size() > 0,
                "onSnapshot must fire at least once over " + totalTicks + " ticks");
        assertTrue(hook.snapshots.size() < totalTicks,
                "onSnapshot firing on every one of " + totalTicks + " ticks would defeat the bounded cadence "
                        + "this exists for");
        for (ProjectileSnapshotEvent event : hook.snapshots) {
            assertEquals(0, Math.floorMod(event.tick().tick() + 1L, ProjectileSystem.SNAPSHOT_INTERVAL_TICKS),
                    "every fired snapshot must land exactly on this round's own cadence tick");
            assertEquals(OVERWORLD, event.dimension());
            assertEquals(new ProjectileKey(1L), event.key());
        }
    }

    @Test
    @DisplayName("live rounds spread their snapshots across the interval instead of bursting on one tick")
    void snapshotCadenceIsSpreadAcrossRoundsRatherThanBursting() {
        newSystem(ALWAYS_FULL_QUALITY);
        RecordingEffectHook hook = new RecordingEffectHook();
        system.addEffectHook(hook);
        int rounds = (int) ProjectileSystem.SNAPSHOT_INTERVAL_TICKS * 4;
        for (long key = 1; key <= rounds; key++) {
            spawn(torpedo(key, Optional.empty(), WorldPoint.ORIGIN, WorldVector.ZERO));
        }

        // One full interval: every live round must report exactly once across it, and no single
        // tick may carry them all. Keying the cadence on the tick alone put every round on the same
        // tick — the same total volume delivered as a burst four times its own average.
        Map<Long, Integer> byTick = new LinkedHashMap<>();
        for (long tick = 1; tick <= ProjectileSystem.SNAPSHOT_INTERVAL_TICKS; tick++) {
            tickAll(new TickStamp(tick));
        }
        for (ProjectileSnapshotEvent event : hook.snapshots) {
            byTick.merge(event.tick().tick(), 1, Integer::sum);
        }

        assertEquals(rounds, hook.snapshots.size(),
                "every live round must report exactly once per interval");
        assertEquals(ProjectileSystem.SNAPSHOT_INTERVAL_TICKS, byTick.size(),
                "the interval's every tick must carry some of the load, not one tick all of it");
        for (Map.Entry<Long, Integer> entry : byTick.entrySet()) {
            assertEquals(rounds / ProjectileSystem.SNAPSHOT_INTERVAL_TICKS, entry.getValue().longValue(),
                    "tick " + entry.getKey() + " must carry an even share of the snapshot load");
        }
    }

    @Test
    @DisplayName("a ship's own retirement removes every projectile it owns from the registry")
    void ownerShipRetirementRemovesItsOwnedProjectiles() {
        newSystem(ALWAYS_FULL_QUALITY);
        spawn(torpedo(1L, Optional.empty(), WorldPoint.ORIGIN, WorldVector.ZERO));
        spawn(new ProjectileState(
                new ProjectileKey(2L), TARGET_SHIP, new ComponentKey(1L), ProjectileTuning.torpedoDefaults(),
                Optional.empty(), new WorldPoint(1, 0, 0), WorldVector.ZERO, 0, LockQuality.NONE,
                ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L));

        ShipHandle activeHandle = new ShipHandle(OWNER_SHIP, ShipEpoch.INITIAL);
        ShipHandle retiredHandle = new ShipHandle(OWNER_SHIP, activeHandle.epoch().next());
        system.onLifecycleTransition(new ShipLifecycleTransition(
                activeHandle, retiredHandle, ShipLifecycleState.ACTIVE, ShipLifecycleState.RETIRED,
                LifecycleReason.FATAL_ERROR, new TickStamp(1L)));

        assertFalse(projectiles.get(new ProjectileKey(1L)).isAvailable(),
                "the retired owner's own round must be removed");
        assertTrue(projectiles.get(new ProjectileKey(2L)).isAvailable(),
                "an unrelated ship's round must be unaffected");
    }

    private ProjectileSystem newSystem(LockQualityProvider lockQuality) {
        system = new ProjectileSystem(projectiles, lockQuality, world, world, world, damage, world);
        return system;
    }

    /**
     * Issue #36's headline guidance claim, and the one an independent review proved nothing
     * asserted: a round steers by what the firing crew <em>believes</em> about the target, not by
     * where the target actually is. The reviewer reverted {@code believedGuidancePoint} to the old
     * truth path and the whole suite still passed, because every projectile test used the
     * no-belief factory and therefore exercised only the fallback.
     *
     * <p>The belief here is put a long way off the hull's real position and on the opposite side,
     * so a round following truth and a round following belief separate immediately and
     * unmistakably.
     */
    @Test
    @DisplayName("a guided round flies at the believed position, not at where the target really is")
    void guidanceFollowsBeliefRatherThanTruth() {
        WorldPoint truth = new WorldPoint(300, 0, 0);
        WorldPoint belief = new WorldPoint(300, 600, 0);
        world.registerShip(TARGET_SHIP, truth, WorldVector.ZERO);
        newSystem((observer, target, tick) -> LockQualityView.believing(
                target, LockQuality.FULL, LockState.LOCKED, belief, WorldVector.ZERO, tick));
        spawn(torpedo(1L, Optional.of(new TargetRef(TARGET_SHIP)), WorldPoint.ORIGIN,
                new WorldVector(10, 0, 0)));

        for (long tick = 1; tick <= 12; tick++) {
            tickAll(new TickStamp(tick));
        }

        ProjectileState flown = projectiles.get(new ProjectileKey(1L)).orElseThrow();
        assertTrue(flown.position().y() > 1.0,
                "a round steering by the belief must climb toward it; it stayed at y="
                        + flown.position().y() + ", which is where the truth is");
        assertTrue(flown.velocity().y() > 0.0, "and it must still be turning that way");
    }

    /**
     * The other half of the same claim: a lock that believes nothing steers by nothing new. This
     * pins the fallback as a test-double path rather than a production one.
     */
    @Test
    @DisplayName("a provider that models no knowledge falls back to the target's own kinematics")
    void aBeliefFreeProviderStillGuides() {
        world.registerShip(TARGET_SHIP, new WorldPoint(300, 600, 0), WorldVector.ZERO);
        newSystem(ALWAYS_FULL_QUALITY);
        spawn(torpedo(1L, Optional.of(new TargetRef(TARGET_SHIP)), WorldPoint.ORIGIN,
                new WorldVector(10, 0, 0)));

        for (long tick = 1; tick <= 12; tick++) {
            tickAll(new TickStamp(tick));
        }

        ProjectileState flown = projectiles.get(new ProjectileKey(1L)).orElseThrow();
        assertTrue(flown.position().y() > 1.0,
                "with no belief supplied the round still steers, by the kinematics fallback");
    }

    /**
     * Issue #36's last criterion, from the weapon's end: a round fired at a decoy follows it, and
     * arrives at nothing.
     *
     * <p>A decoy wears a reserved {@code ShipKey}, so it can be designated, locked and fired at
     * exactly like a hull — that is the point of a decoy, and what makes an emitter worth its power
     * and heat. Safety is not a check on the target; it is that a round damages whatever ship
     * occupies the space it reaches, and no ship occupies a decoy's. The round flies the whole way
     * and finds nobody home.
     */
    @Test
    @DisplayName("a round fired at a decoy follows it, and damages nothing when it gets there")
    void aRoundFollowsADecoyAndHitsNothing() {
        WorldPoint decoyPosition = new WorldPoint(300, 600, 0);
        ShipKey phantom = DecoyIdentity.ofSequence(0L);
        assertTrue(phantom.reserved(), "the premise of this test is an unresolvable target");
        // Deliberately not registered with the world: a decoy is a key no adapter ever minted.
        newSystem((observer, target, tick) -> LockQualityView.believing(
                target, LockQuality.FULL, LockState.LOCKED, decoyPosition, WorldVector.ZERO, tick));
        spawn(torpedo(1L, Optional.of(new TargetRef(phantom)), WorldPoint.ORIGIN,
                new WorldVector(10, 0, 0)));

        List<DamageResult<QueuedDamage>> damage = new ArrayList<>();
        for (long tick = 1; tick <= 12; tick++) {
            damage.addAll(tickAll(new TickStamp(tick)));
        }

        ProjectileState flown = projectiles.get(new ProjectileKey(1L)).orElseThrow();
        assertTrue(flown.position().y() > 1.0,
                "the round must steer at the decoy it was fired at; it stayed at y="
                        + flown.position().y());
        assertTrue(damage.isEmpty(),
                "a decoy must never author damage: hit validation is spatial, and there is no "
                        + "hull at a decoy's position to claim the round");
    }

    private void launchOffsetAt(ShipKey target) {
        ProjectileAim aim = new ProjectileAim(new ModelVector(0, 120, 0), Rotation.IDENTITY);
        spawn(new ProjectileState(new ProjectileKey(1L), OWNER_SHIP, new ComponentKey(1L),
                ProjectileTuning.torpedoDefaults(), Optional.of(new TargetRef(target)), WorldPoint.ORIGIN,
                new WorldVector(10, 0, 0), 0, LockQuality.NONE, ProjectilePhase.IN_FLIGHT,
                new TickStamp(0L), 1L, Optional.empty(), Optional.of(aim)));
    }

    @Test
    void theChosenPointTurnsWithBeliefAndSurvivesLossAndReacquisition() {
        world.registerShip(TARGET_SHIP, new WorldPoint(300, 0, -600), WorldVector.ZERO);
        newSystem((observer, target, tick) -> {
            if (tick.tick() == 2L) {
                return LockQualityView.none(target, tick);
            }
            Rotation turn = Rotation.ofAxisAngle(1, 0, 0, Math.PI / 2);
            return new LockQualityView(target, LockQuality.FULL, LockState.LOCKED,
                    Optional.of(new WorldPoint(300, 0, 0)), Optional.of(WorldVector.ZERO), tick,
                    tick.tick() > 2L ? Optional.of(turn) : Optional.empty());
        });
        launchOffsetAt(TARGET_SHIP);
        tickAll(new TickStamp(1L));
        ProjectileState first = projectiles.get(new ProjectileKey(1L)).orElseThrow();
        assertTrue(first.velocity().y() > 0, "initial solved offset must survive launch");
        tickAll(new TickStamp(2L));
        ProjectileState lost = projectiles.get(first.key()).orElseThrow();
        assertEquals(first.guidanceAim(), lost.guidanceAim());
        assertEquals(0.0, lost.velocity().z(), 1e-9, "coast until the lock returns");
        tickAll(new TickStamp(3L));
        ProjectileState regained = projectiles.get(first.key()).orElseThrow();
        assertTrue(regained.velocity().z() > 0, "the new belief moves the chosen point around the hull");
        assertEquals(LockQuality.FULL, regained.lastQuality());
    }

    @Test
    void aChosenAimWithoutBeliefCannotUseServerKinematics() {
        world.registerShip(TARGET_SHIP, new WorldPoint(300, -600, 0), WorldVector.ZERO);
        newSystem(ALWAYS_FULL_QUALITY);
        launchOffsetAt(TARGET_SHIP);
        tickAll(new TickStamp(1L));
        assertEquals(0.0, projectiles.get(new ProjectileKey(1L)).orElseThrow().velocity().y(), 1e-9);
    }

    @Test
    void aMovingDecoyWithNoFrameStillDrawsAnAimedRound() {
        ShipKey phantom = DecoyIdentity.ofSequence(0L);
        newSystem((observer, target, tick) -> LockQualityView.believing(target, LockQuality.FULL,
                LockState.LOCKED, new WorldPoint(300, -120, tick.tick() * 10), new WorldVector(0, 0, 200), tick));
        launchOffsetAt(phantom);
        for (long tick = 1; tick <= 5; tick++) {
            tickAll(new TickStamp(tick));
        }
        ProjectileState flown = projectiles.get(new ProjectileKey(1L)).orElseThrow();
        assertTrue(flown.position().z() > 0.0);
        assertEquals(0.0, flown.position().y(), 1e-9, "use the last solved offset on the moving belief");
    }

    private void spawn(ProjectileState state) {
        projectiles.spawn(OVERWORLD, state).orElseThrow();
    }

    private List<DamageResult<QueuedDamage>> tickAll(TickStamp tick) {
        shields.bindActiveFrames(world, world, tick);
        damage.beginTick(tick);
        return system.tick(OVERWORLD, tick);
    }

    private static ProjectileState torpedo(
            long keyValue, Optional<TargetRef> target, WorldPoint position, WorldVector velocity) {
        return new ProjectileState(
                new ProjectileKey(keyValue), OWNER_SHIP, new ComponentKey(1L), ProjectileTuning.torpedoDefaults(),
                target, position, velocity, 0, LockQuality.NONE, ProjectilePhase.IN_FLIGHT,
                new TickStamp(0L), 1L);
    }

    private static ProjectileState missile(
            long keyValue, Optional<TargetRef> target, WorldPoint position, WorldVector velocity) {
        return new ProjectileState(
                new ProjectileKey(keyValue), OWNER_SHIP, new ComponentKey(1L), ProjectileTuning.missileDefaults(),
                target, position, velocity, 0, LockQuality.NONE, ProjectilePhase.IN_FLIGHT,
                new TickStamp(0L), 1L);
    }

    private static WorldVector unitVelocity(ProjectileState state) {
        return normalize(state.velocity());
    }

    private static WorldVector normalize(WorldVector vector) {
        return vector.scaled(1.0 / vector.length());
    }

    private static double headingErrorDegrees(ProjectileState state, WorldPoint trueTargetPosition) {
        WorldVector velocity = state.velocity();
        if (velocity.length() == 0.0) {
            return 180.0;
        }
        WorldVector toTarget = trueTargetPosition.minus(state.position());
        double cos = velocity.dot(toTarget) / (velocity.length() * toTarget.length());
        double clamped = Math.max(-1.0, Math.min(1.0, cos));
        return Math.toDegrees(Math.acos(clamped));
    }

    /** Records every {@code onSnapshot} event a {@link ProjectileSystem} notifies it about. */
    private static final class RecordingEffectHook implements ProjectileEffectHook {
        private final List<ProjectileSnapshotEvent> snapshots = new ArrayList<>();

        @Override
        public void onSnapshot(ProjectileSnapshotEvent event) {
            snapshots.add(event);
        }
    }

    /** Full quality through {@code fullUntilTick} inclusive, then lost. */
    private static final class ThresholdLockQualityProvider implements LockQualityProvider {
        private final long fullUntilTick;

        ThresholdLockQualityProvider(long fullUntilTick) {
            this.fullUntilTick = fullUntilTick;
        }

        @Override
        public LockQualityView query(ShipHandle observer, TargetRef target, TickStamp tick) {
            LockQuality quality = tick.tick() <= fullUntilTick ? LockQuality.FULL : LockQuality.NONE;
            return LockQualityView.of(target, quality, tick);
        }
    }
}

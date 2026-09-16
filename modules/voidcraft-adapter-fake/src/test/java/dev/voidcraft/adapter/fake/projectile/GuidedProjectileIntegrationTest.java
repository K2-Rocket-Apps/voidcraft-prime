package dev.voidcraft.adapter.fake.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.adapter.fake.lock.ScriptedLockQualityProvider;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.lock.DefaultLockQualityProvider;
import dev.voidcraft.domain.lock.LockQualityProvider;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.projectile.ProjectileSystem;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.projectile.GuidanceMode;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.projectile.PropulsionSpec;
import dev.voidcraft.model.projectile.WarheadSpec;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Production composition against the real Ship API fake: proves {@link ProjectileSystem#tick}'s
 * guidance/motion/collision/detonation loop connects the REAL {@link ProjectileRegistry}, the REAL
 * {@link DamageEngine} (with a real {@link ComponentRegistry} behind it), and a real {@link
 * FakeShipWorld} — mirroring {@code WeaponFireIntegrationTest
 * .chargedBeamHittingThePlateDamagesTheHullThroughTheRealPipeline}'s assertion style (a real Ship
 * API cell mutated), sourced from a real detonation instead of a raycast.
 *
 * <p><b>This file's job is integration, not guidance-math correctness.</b> {@code
 * ProjectileSystemTest} (Task 9's own unit test, against a hand-rolled {@code ProjectileTestWorld})
 * already proves lead prediction, turn-rate-limited convergence, and the tick/second unit
 * conversion. Every scenario below reuses Task 9's own proven spawn/target/tick numbers so this file
 * is not gambling on new geometry; it only swaps the hand-rolled fake for the real one and adds real
 * {@link DamageEngine} commit assertions.
 *
 * <p><b>Target-ship geometry judgment call:</b> the target is a hand-built block via {@link
 * FakeShipWorld#addShip}, not {@link FakeShipWorld#withOnePlateShip()}, and two things about its
 * shape are deliberate:
 *
 * <ul>
 *   <li>Not {@code withOnePlateShip}'s plate: {@link ProjectileSystem}'s lead prediction always
 *       steers toward the target ship's {@code ShipKinematics.frame().worldAnchor()} (production
 *       code, not a test choice), and that plate's own fixture deliberately hollows out exactly its
 *       anchor cell ({@code PLATE_HATCH}, ADR-0006 D6's claim-is-not-occupancy design) — it was built
 *       for weapon *raycast* tests that aim at an arbitrary non-anchor cell. Guidance homing in on a
 *       hollow anchor is not a property this task should be gambling on.
 *   <li>Not a single-layer plate, and not a dense cube either: two earlier drafts of this fixture
 *       tried both and both failed for real, distinct reasons (see this task's report for the actual
 *       traces that pinned each one down). A single 1-cell-thick wall let a fast, fully-accelerated
 *       torpedo (up to 8 m/tick) tunnel clean through it between two discrete simulation ticks. A
 *       dense solid cube let a bounded blast plan spend its whole work budget clearing entry-face
 *       cells before ever reaching a hand-picked "centre" sample cell buried deeper inside it. The
 *       block below is instead a single-cell-wide "spine" 31 cells long, lying exactly along the
 *       approach axis every scenario in this file closes on: its length (comfortably above every
 *       speed used here, mirroring {@code ProjectileSystemTest}'s own {@code makeSolid} javadoc
 *       reasoning — "sized generously... so a single tick's position step cannot jump clean over
 *       it") makes a hit unavoidable by pigeonhole, while its one-cell width keeps any single hit's
 *       blast working against a handful of neighbouring spine cells rather than a dense mass. The
 *       hull-mutation assertion then checks whether *any* of the target's known cells stopped being
 *       solid, rather than betting on one predicted impact cell — a detonation's exact impact point
 *       is the output of a live guidance/motion simulation here, not a fixed input the way a
 *       raycast's exact cell is.
 * </ul>
 *
 * <p><b>Lifecycle-listener judgment call:</b> both ships are driven through {@code world.suspend}/
 * {@code world.reload} after every system is registered as a listener, exactly mirroring {@code
 * WeaponFireIntegrationTest}'s own sequence, even though nothing here fires a weapon or moves power.
 * An earlier draft of this fixture skipped that dance, reasoning a launch/projectile scenario has
 * nothing to do with shields — and every detonation then failed {@code SHIP_NOT_LOADED} at the real
 * {@code ShieldSystem}'s resolution stage, because a ship born {@code ACTIVE} via {@link
 * FakeShipWorld#addShip} was never announced to a listener attached after the fact. See this task's
 * report for the trace that found it.
 */
class GuidedProjectileIntegrationTest {

    private static final BlockTypeId STONE = FakeShipWorld.STONE;
    private static final WorldPoint OWNER_AT = WorldPoint.ORIGIN;
    private static final WorldPoint TARGET_AT = new WorldPoint(300, 0, 0);

    @Test
    void delayedProjectileDetonationRetainsItsOriginalAttacker() {
        ActorKey actor = new ActorKey(71L);
        Fixture fixture = fixture(true, hit -> hit.provenance().isPresent()
                && hit.provenance().orElseThrow().actor().equals(actor)
                ? ProtectionVerdict.ALLOW : ProtectionVerdict.deny("ATTACKER_UNKNOWN"));
        ProjectileSystem system = fixture.newSystem(
                new DefaultLockQualityProvider(fixture.world.state(), fixture.world.directory(), 2000));
        ProjectileState original = torpedo(
                1L, Optional.of(fixture.target()), WorldPoint.ORIGIN, WorldVector.ZERO);
        fixture.spawn(new ProjectileState(original.key(), original.ownerShip(),
                original.sourceLauncher(), original.tuning(), original.target(),
                original.position(), original.velocity(), original.travelledMetres(),
                original.lastQuality(), original.phase(), original.spawnedAt(), original.sequence(),
                Optional.of(DamageProvenance.automation(actor, fixture.ownerShip()))));

        for (long tick = 1; tick <= 70; tick++) {
            fixture.tickAll(system, new TickStamp(tick));
        }

        assertTrue(fixture.anyTargetCellCleared());
    }

    @Test
    @DisplayName("a guided torpedo against a stationary target detonates and mutates a real Ship API cell")
    void staticTargetConnectsThroughTheRealPipelineAndMutatesAHullCell() {
        Fixture fixture = fixture(true);
        LockQualityProvider quality =
                new DefaultLockQualityProvider(fixture.world.state(), fixture.world.directory(), 2000);
        ProjectileSystem system = fixture.newSystem(quality);
        fixture.spawn(torpedo(1L, Optional.of(fixture.target()), WorldPoint.ORIGIN, WorldVector.ZERO));

        List<DamageResult<QueuedDamage>> submitted = new ArrayList<>();
        for (long tick = 1; tick <= 70; tick++) {
            submitted.addAll(fixture.tickAll(system, new TickStamp(tick)));
        }

        assertEquals(1, submitted.size(), "exactly one detonation should have occurred");
        assertTrue(submitted.get(0).isAvailable(), "a well-formed detonation against a bound frame must queue");
        assertFalse(fixture.projectiles.get(new ProjectileKey(1L)).isAvailable(),
                "a detonated round must be removed from the real registry");
        assertTrue(fixture.anyTargetCellCleared(),
                "a hit through the real pipeline must mutate a real Ship API cell");
    }

    @Test
    @DisplayName("guidance against a slowly moving target still connects through the real Ship API kinematics port")
    void movingTargetGuidanceConnectsThroughRealKinematics() {
        Fixture fixture = fixture(true);
        LockQualityProvider quality =
                new DefaultLockQualityProvider(fixture.world.state(), fixture.world.directory(), 2000);
        ProjectileSystem system = fixture.newSystem(quality);
        WorldVector targetVelocityPerSecond = new WorldVector(0, 10, 0);
        fixture.world.setVelocities(fixture.targetShip, targetVelocityPerSecond, WorldVector.ZERO);
        assertTrue(fixture.world.state().kinematicsOf(fixture.world.handleOf(fixture.targetShip))
                .orElseThrow().linearVelocityMetresPerSecond().length() > 0.0,
                "the fixture must actually report a moving target through the real kinematics port");
        fixture.spawn(torpedo(1L, Optional.of(fixture.target()), WorldPoint.ORIGIN, WorldVector.ZERO));

        List<DamageResult<QueuedDamage>> submitted = new ArrayList<>();
        WorldVector perTick = targetVelocityPerSecond.scaled(1.0 / 20.0);
        for (long tick = 1; tick <= 110; tick++) {
            fixture.world.reposition(fixture.targetShip, TARGET_AT.plus(perTick.scaled(tick)), Rotation.IDENTITY);
            submitted.addAll(fixture.tickAll(system, new TickStamp(tick)));
        }

        assertEquals(1, submitted.size(),
                "a slowly drifting target must still be run down by real lead-prediction guidance");
        assertTrue(submitted.get(0).isAvailable());
    }

    @Test
    @DisplayName("guidance against a rotating target still connects through the real ship transform")
    void rotatingTargetGuidanceStillConnectsThroughTheRealShipTransform() {
        Fixture fixture = fixture(true);
        LockQualityProvider quality =
                new DefaultLockQualityProvider(fixture.world.state(), fixture.world.directory(), 2000);
        ProjectileSystem system = fixture.newSystem(quality);
        fixture.spawn(torpedo(1L, Optional.of(fixture.target()), WorldPoint.ORIGIN, WorldVector.ZERO));

        List<DamageResult<QueuedDamage>> submitted = new ArrayList<>();
        for (long tick = 1; tick <= 90; tick++) {
            // The target's orientation changes every tick while its anchor stays put: a roll of
            // three degrees per tick about the approach axis, which is a real, continuously changing
            // ShipFrame rather than the Rotation.IDENTITY every other case in this file uses. That
            // is the point — the issue's required tests name "static/moving/rotating targets", and
            // until this case existed nothing here ever handed ProjectileSystem a target whose
            // transform was not the identity.
            //
            // Rolling about the approach axis specifically, rather than yawing: a hull's solid cells
            // sweep through world space as it turns, so with an arbitrary tumble whether a given
            // discrete tick step lands inside a solid cell is partly luck of the angle — a flaky
            // test dressed up as a guidance assertion. A roll keeps the collision deterministic
            // while still forcing every world/model conversion (ShipFrame.toModel in
            // ProjectileSystem.sampleSolid, ShipFrame.toWorld in the blast plan) through a non-
            // identity rotation on every one of the ninety ticks below.
            Rotation rolled = Rotation.ofAxisAngle(1, 0, 0, Math.toRadians(3.0 * tick));
            fixture.world.reposition(fixture.targetShip, TARGET_AT, rolled);
            submitted.addAll(fixture.tickAll(system, new TickStamp(tick)));
        }

        assertEquals(1, submitted.size(),
                "a rotating target must still be run down and struck through the real ship transform");
        assertTrue(submitted.get(0).isAvailable(), "the detonation against a rotating hull must queue");
        assertFalse(fixture.projectiles.get(new ProjectileKey(1L)).isAvailable(),
                "a detonated round must be removed from the real registry");
        assertTrue(fixture.anyTargetCellCleared(),
                "a hit on a rotating hull must mutate a real Ship API cell");
    }

    @Test
    @DisplayName("a lock-quality drop mid-flight freezes guidance through the real ScriptedLockQualityProvider")
    void qualityDegradationMidFlightFreezesGuidanceThroughTheRealFixture() {
        Fixture fixture = fixture(true);
        ScriptedLockQualityProvider scripted = new ScriptedLockQualityProvider();
        scripted.stage(fixture.target(), LockQuality.FULL);
        ProjectileSystem system = fixture.newSystem(scripted);
        fixture.spawn(torpedo(1L, Optional.of(fixture.target()), WorldPoint.ORIGIN, WorldVector.ZERO));

        List<DamageResult<QueuedDamage>> submitted = new ArrayList<>();
        long dropTick = 5;
        for (long tick = 1; tick <= 40; tick++) {
            if (tick > dropTick) {
                scripted.stageForTick(fixture.target(), new TickStamp(tick), LockQuality.NONE);
                // The target relocates far away the instant quality is lost. If guidance were still
                // tracking it, the round would curve to follow; frozen guidance instead keeps flying
                // its last heading straight through where the target used to be.
                fixture.world.reposition(fixture.targetShip, new WorldPoint(-5000, 300, 0), Rotation.IDENTITY);
            }
            submitted.addAll(fixture.tickAll(system, new TickStamp(tick)));
        }

        assertTrue(submitted.isEmpty(), "a round that lost lock before reaching a since-relocated target must miss");
        ProjectileState afterLoss = fixture.projectiles.get(new ProjectileKey(1L)).orElseThrow();
        assertEquals(LockQuality.NONE, afterLoss.lastQuality(),
                "the scripted degradation must be visible on the real live ProjectileState");
        assertEquals(ProjectilePhase.IN_FLIGHT, afterLoss.phase());
    }

    @Test
    @DisplayName("a tiny-range round self-destructs through the real registry with nothing submitted to damage")
    void missSelfDestructsWithNoDamageSubmittedThroughTheRealPipeline() {
        Fixture fixture = fixture(false);
        ProjectileSystem system = fixture.newSystem(GuidedProjectileIntegrationTest::alwaysFull);
        ProjectileTuning tinyRange = new ProjectileTuning(
                new PropulsionSpec(5, 5, 9000, 10), WarheadSpec.missileDefaults(), GuidanceMode.UNGUIDED);
        fixture.spawn(new ProjectileState(
                new ProjectileKey(1L), fixture.ownerShip, new ComponentKey(1L),
                tinyRange, Optional.empty(), WorldPoint.ORIGIN, new WorldVector(5, 0, 0), 0, LockQuality.NONE,
                ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L));

        List<DamageResult<QueuedDamage>> submitted = new ArrayList<>();
        for (long tick = 1; tick <= 5; tick++) {
            submitted.addAll(fixture.tickAll(system, new TickStamp(tick)));
        }

        assertTrue(submitted.isEmpty(), "a self-destructed round must not submit anything to the real DamageEngine");
        assertFalse(fixture.projectiles.get(new ProjectileKey(1L)).isAvailable(),
                "an out-of-range round must be removed from the real registry");
    }

    @Test
    @DisplayName("an unguided round with no target still detonates via CONTACT on a real obstacle in its path")
    void collisionWithoutATargetStillDetonatesViaContactFuse() {
        Fixture fixture = fixture(true);
        ProjectileSystem system = fixture.newSystem(GuidedProjectileIntegrationTest::alwaysFull);
        ProjectileTuning unguidedTorpedo = new ProjectileTuning(
                ProjectileTuning.torpedoDefaults().propulsion(), ProjectileTuning.torpedoDefaults().warhead(),
                GuidanceMode.UNGUIDED);
        fixture.spawn(new ProjectileState(
                new ProjectileKey(1L), fixture.ownerShip, new ComponentKey(1L),
                unguidedTorpedo, Optional.empty(), WorldPoint.ORIGIN, new WorldVector(8, 0, 0), 0, LockQuality.NONE,
                ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L));

        List<DamageResult<QueuedDamage>> submitted = new ArrayList<>();
        for (long tick = 1; tick <= 70; tick++) {
            submitted.addAll(fixture.tickAll(system, new TickStamp(tick)));
        }

        assertEquals(1, submitted.size(), "an unguided round flying straight at an obstacle must still detonate");
        assertTrue(submitted.get(0).isAvailable());
        assertFalse(fixture.projectiles.get(new ProjectileKey(1L)).isAvailable());
        assertTrue(fixture.anyTargetCellCleared(), "the CONTACT detonation must mutate a real hull cell");
    }

    private static LockQualityView alwaysFull(ShipHandle observer, TargetRef target, TickStamp tick) {
        return new LockQualityView(target, LockQuality.FULL, tick);
    }

    private static ProjectileState torpedo(
            long keyValue, Optional<TargetRef> target, WorldPoint position, WorldVector velocity) {
        return new ProjectileState(
                new ProjectileKey(keyValue), new ShipKey(1L), new ComponentKey(1L),
                ProjectileTuning.torpedoDefaults(), target, position, velocity, 0, LockQuality.NONE,
                ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L);
    }

    private static Fixture fixture(boolean solidTarget) {
        return fixture(solidTarget, ProtectionPolicy.ALLOW_ALL);
    }

    private static Fixture fixture(boolean solidTarget, ProtectionPolicy protection) {
        FakeShipWorld world = new FakeShipWorld();
        ShipFrame ownerFrame = new ShipFrame(
                FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN, OWNER_AT, Rotation.IDENTITY, 1.0);
        ShipKey ownerShip = world.addShip(ownerFrame, new MassProperties(1000.0, ModelPoint.ORIGIN), Map.of());

        // A single-cell-wide "spine" 31 cells long, lying exactly along the approach axis (+X) that
        // every scenario below closes on, not a thick/dense block: see the class javadoc's
        // "target-ship geometry judgment call" for why. Its length (31 m, comfortably above every
        // speed used in this file) makes a hit unavoidable by pigeonhole — no single discrete tick
        // step can jump clean over it — while its width (one cell) keeps any one hit's blast working
        // against a handful of neighbouring spine cells rather than a dense interior mass a bounded
        // blast plan can spend its whole budget probing without ever clearing the sampled cell.
        Map<BlockCell, BlockTypeId> targetBlocks = new LinkedHashMap<>();
        if (solidTarget) {
            for (int x = -15; x <= 15; x++) {
                targetBlocks.put(new BlockCell(x, 0, 0), STONE);
            }
        }
        ShipFrame targetFrame = new ShipFrame(
                FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN, TARGET_AT, Rotation.IDENTITY, 1.0);
        ShipKey targetShip =
                world.addShip(targetFrame, new MassProperties(1000.0, ModelPoint.ORIGIN), targetBlocks);

        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        ComponentRegistry registry = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        ShieldSystem shields = new ShieldSystem(registry, Optional.empty());
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
        DamageEngine damage = new DamageEngine(
                world.directory(), world.state(), world.blocks(), registry, shields, shieldPower,
                ProductionMaterialCatalog.create(), DamageConfig.defaults(DamageTier.S), protection,
                new DamageState(DamageRuntimeConfig.defaults()), new BoundedInvalidationQueue(64), Optional.empty());
        ProjectileRegistry projectiles = new ProjectileRegistry();

        // Mirrors WeaponFireIntegrationTest's own wiring order exactly: topology/allocation/shields/
        // shieldPower/damage all only learn a ship exists through a real lifecycle transition. Both
        // ships here were born ACTIVE (FakeShipWorld#addShip), so without forcing one through
        // suspend/reload after these listeners are attached, ShieldSystem.resolve treats the target
        // as unknown and every detonation's shield-resolution stage fails SHIP_NOT_LOADED before it
        // ever reaches a block mutation — a real integration finding from this task, not a guess (see
        // this task's report for the full trace that pinned it down).
        registry.addListener(topology);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(topology);
        world.lifecycle().addLifecycleListener(allocation);
        world.lifecycle().addLifecycleListener(shields);
        world.lifecycle().addLifecycleListener(shieldPower);
        world.lifecycle().addLifecycleListener(damage);
        for (ShipKey ship : List.of(ownerShip, targetShip)) {
            world.suspend(ship);
            world.reload(ship);
        }
        return new Fixture(world, ownerShip, targetShip, targetBlocks.keySet(), projectiles, shields, damage);
    }

    private record Fixture(
            FakeShipWorld world,
            ShipKey ownerShip,
            ShipKey targetShip,
            Set<BlockCell> targetCells,
            ProjectileRegistry projectiles,
            ShieldSystem shields,
            DamageEngine damage) {

        TargetRef target() {
            return new TargetRef(targetShip);
        }

        ProjectileSystem newSystem(LockQualityProvider quality) {
            return new ProjectileSystem(
                    projectiles, quality, world.state(), world.locator(), world.blocks(), damage, world.directory());
        }

        void spawn(ProjectileState state) {
            projectiles.spawn(FakeShipWorld.OVERWORLD, state).orElseThrow();
        }

        List<DamageResult<QueuedDamage>> tickAll(ProjectileSystem system, TickStamp tick) {
            shields.bindActiveFrames(world.directory(), world.state(), tick);
            damage.beginTick(tick);
            List<DamageResult<QueuedDamage>> results = system.tick(FakeShipWorld.OVERWORLD, tick);
            damage.resolveQueued();
            damage.commitResolved();
            return results;
        }

        /**
         * Whether any of the target's originally-solid cells stopped being solid. A detonation's
         * exact impact cell is the output of a live guidance/motion simulation, not a fixed input
         * (unlike a raycast's exact cell), so this checks the whole known block set rather than one
         * hand-picked cell — see the class javadoc.
         */
        boolean anyTargetCellCleared() {
            ShipHandle handle = world.handleOf(targetShip);
            for (BlockCell cell : targetCells) {
                if (!world.blocks().sample(handle, cell).orElseThrow().solid()) {
                    return true;
                }
            }
            return false;
        }
    }
}

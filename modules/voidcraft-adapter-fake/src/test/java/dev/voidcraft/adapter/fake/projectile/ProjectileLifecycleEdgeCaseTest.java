package dev.voidcraft.adapter.fake.projectile;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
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
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.projectile.ProjectileSystem;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Edge cases in {@link ProjectileSystem}'s handling of a ship becoming unavailable, unloaded, or
 * relocated mid-flight, against a real {@link FakeShipWorld} rather than {@code
 * ProjectileSystemTest}'s hand-rolled {@code ProjectileTestWorld}. Each case reuses production
 * lifecycle transitions the fake actually models ({@link FakeShipWorld#suspend}, {@link
 * FakeShipWorld#retire}, {@link FakeShipWorld#moveToDimension}) rather than fabricating one.
 *
 * <p><b>Stale/replayed launch commands:</b> covered by {@code
 * LauncherFireIntegrationTest.aSecondImmediateLaunchRequestIsRefusedByCooldownWithoutDoubleSpendingAmmo}
 * — not re-derived here.
 */
class ProjectileLifecycleEdgeCaseTest {

    // Deliberately far outside FakeShipWorld's own auto-incrementing key range (this fixture's two
    // real ships are keys 1 and 2), so this never accidentally collides with a real ship's own key.
    private static final ShipKey UNRELATED_SHIP_KEY = new ShipKey(999L);

    @Test
    @DisplayName("an unloaded target's kinematics refusal does not crash the tick and the round keeps coasting")
    void unloadedTargetKinematicsRefusalDoesNotCrashAndRoundKeepsCoasting() {
        Fixture fixture = fixture();
        fixture.spawn(torpedo(fixture.ownerShip, Optional.of(fixture.target()),
                WorldPoint.ORIGIN, new WorldVector(1, 0, 0)));

        for (long tick = 1; tick <= 5; tick++) {
            fixture.tickAll(new TickStamp(tick));
        }
        WorldVector directionBeforeUnload = unit(fixture.projectiles.get(new ProjectileKey(1L)).orElseThrow());

        // Neither QUIESCING nor SUSPENDED is ACTIVE, so ShipStatePort.kinematicsOf (and frameOf)
        // now refuse for the target, per FakeShipWorld's own refusalFor gate.
        fixture.world.suspend(fixture.targetShip);

        assertDoesNotThrow(() -> {
            for (long tick = 6; tick <= 12; tick++) {
                fixture.tickAll(new TickStamp(tick));
            }
        }, "an unavailable target's kinematics must not crash the tick");

        var after = fixture.projectiles.get(new ProjectileKey(1L));
        assertTrue(after.isAvailable(), "the round is an independent object and must still be simulated");
        WorldVector directionAfterUnload = unit(after.orElseThrow());
        assertEquals(directionBeforeUnload.x(), directionAfterUnload.x(), 1e-9,
                "guidance must freeze on the last heading once the target's kinematics become unavailable");
        assertEquals(directionBeforeUnload.y(), directionAfterUnload.y(), 1e-9);
        assertEquals(directionBeforeUnload.z(), directionAfterUnload.z(), 1e-9);
        assertEquals(ProjectilePhase.IN_FLIGHT, after.orElseThrow().phase());
    }

    @Test
    @DisplayName("suspending (not retiring) the launching ship does not retroactively destroy its own already-"
            + "spawned round")
    void suspendingTheLaunchingShipDoesNotDestroyAlreadySpawnedProjectiles() {
        Fixture fixture = fixture();
        fixture.spawn(torpedo(fixture.ownerShip, Optional.empty(), WorldPoint.ORIGIN, WorldVector.ZERO));

        // ACTIVE -> QUIESCING -> SUSPENDED: a temporary, non-terminal departure from ACTIVE.
        // ProjectileSystem.onLifecycleTransition is gated on ShipLifecycleState.RETIRED specifically
        // (its own javadoc: "a projectile is an independent object once launched"), so this must not
        // touch the round at all.
        fixture.world.suspend(fixture.ownerShip);

        assertTrue(fixture.projectiles.get(new ProjectileKey(1L)).isAvailable(),
                "a merely-suspended launching ship must not retroactively destroy its own round");
    }

    @Test
    @DisplayName("retiring (tombstoning) the launching ship does destroy its already-spawned round, per Task 9's "
            + "actual chosen design")
    void retiringTheLaunchingShipDoesDestroyItsOwnAlreadySpawnedProjectiles() {
        Fixture fixture = fixture();
        fixture.spawn(torpedo(fixture.ownerShip, Optional.empty(), WorldPoint.ORIGIN, WorldVector.ZERO));
        fixture.spawn(new ProjectileState(
                new ProjectileKey(2L), UNRELATED_SHIP_KEY, new ComponentKey(1L), ProjectileTuning.torpedoDefaults(),
                Optional.empty(), new WorldPoint(1, 0, 0), WorldVector.ZERO, 0, LockQuality.NONE,
                ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L));

        // ACTIVE -> RETIRED: the permanent tombstone transition. This is the one case Task 9's own
        // design deliberately treats differently from a temporary departure: see
        // ProjectileSystem.onLifecycleTransition's own javadoc for why the gate is exactly this
        // transition and no other.
        fixture.world.retire(fixture.ownerShip);

        assertFalse(fixture.projectiles.get(new ProjectileKey(1L)).isAvailable(),
                "the retired owner's own round must be removed, per the production design's own choice");
        assertTrue(fixture.projectiles.get(new ProjectileKey(2L)).isAvailable(),
                "an unrelated ship's round must be unaffected by another ship's retirement");
    }

    @Test
    @DisplayName("a targeted ship changing dimension mid-flight does not crash and cannot produce a stale "
            + "cross-dimension detonation")
    void targetDimensionChangeDoesNotCrashAndCannotDetonateAcrossDimensions() {
        Fixture fixture = fixture();
        fixture.spawn(torpedo(fixture.ownerShip, Optional.of(fixture.target()),
                WorldPoint.ORIGIN, new WorldVector(1, 0, 0)));

        List<DamageResult<QueuedDamage>> submitted = new ArrayList<>();
        for (long tick = 1; tick <= 20; tick++) {
            submitted.addAll(fixture.tickAll(new TickStamp(tick)));
        }

        // ProjectileRegistry.allInDimension's own javadoc: a projectile carries no dimension of its
        // own on ProjectileState; this system.tick(dimension, ...) call is always for OVERWORLD, so
        // the target ship leaving OVERWORLD must make it permanently unreachable to THIS tick loop's
        // collision check, no matter what its kinematics keep reporting.
        assertDoesNotThrow(() -> fixture.world.moveToDimension(
                fixture.targetShip, FakeShipWorld.DEEP_SPACE, new WorldPoint(500, 0, 0)),
                "a real dimension change must not crash the fixture");

        assertDoesNotThrow(() -> {
            for (long tick = 21; tick <= 90; tick++) {
                submitted.addAll(fixture.tickAll(new TickStamp(tick)));
            }
        }, "continuing to tick a round whose target left this dimension must not crash");

        assertTrue(submitted.isEmpty(),
                "a target that changed dimension must never again satisfy this dimension's own collision check");
        assertTrue(fixture.projectiles.get(new ProjectileKey(1L)).isAvailable(),
                "the round must still be a live, independently simulated object");
    }

    private static ProjectileState torpedo(
            ShipKey owner, Optional<TargetRef> target, WorldPoint position, WorldVector velocity) {
        return new ProjectileState(
                new ProjectileKey(1L), owner, new ComponentKey(1L), ProjectileTuning.torpedoDefaults(),
                target, position, velocity, 0, LockQuality.NONE, ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L);
    }

    private static WorldVector unit(ProjectileState state) {
        return state.velocity().scaled(1.0 / state.velocity().length());
    }

    private static Fixture fixture() {
        FakeShipWorld world = new FakeShipWorld();
        ShipFrame ownerFrame = new ShipFrame(
                FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
        ShipKey ownerShip = world.addShip(ownerFrame, new MassProperties(1000.0, ModelPoint.ORIGIN), Map.of());
        ShipFrame targetFrame = new ShipFrame(
                FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN, new WorldPoint(500, 0, 0), Rotation.IDENTITY, 1.0);
        ShipKey targetShip = world.addShip(targetFrame, new MassProperties(1000.0, ModelPoint.ORIGIN), Map.of());

        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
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
                new MaterialCatalog(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()), new BoundedInvalidationQueue(64), Optional.empty());
        ProjectileRegistry projectiles = new ProjectileRegistry();
        LockQualityProvider alwaysFull =
                (observer, target, tick) -> new LockQualityView(target, LockQuality.FULL, tick);
        ProjectileSystem system = new ProjectileSystem(
                projectiles, alwaysFull, world.state(), world.locator(), world.blocks(), damage, world.directory());
        world.lifecycle().addLifecycleListener(system);
        return new Fixture(world, ownerShip, targetShip, projectiles, shields, damage, system);
    }

    private record Fixture(
            FakeShipWorld world,
            ShipKey ownerShip,
            ShipKey targetShip,
            ProjectileRegistry projectiles,
            ShieldSystem shields,
            DamageEngine damage,
            ProjectileSystem system) {

        TargetRef target() {
            return new TargetRef(targetShip);
        }

        void spawn(ProjectileState state) {
            projectiles.spawn(FakeShipWorld.OVERWORLD, state).orElseThrow();
        }

        List<DamageResult<QueuedDamage>> tickAll(TickStamp tick) {
            shields.bindActiveFrames(world.directory(), world.state(), tick);
            damage.beginTick(tick);
            List<DamageResult<QueuedDamage>> results = system.tick(FakeShipWorld.OVERWORLD, tick);
            damage.resolveQueued();
            damage.commitResolved();
            return results;
        }
    }
}

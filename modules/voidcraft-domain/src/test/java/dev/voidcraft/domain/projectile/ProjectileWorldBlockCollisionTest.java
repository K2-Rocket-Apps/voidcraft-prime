package dev.voidcraft.domain.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.model.weapon.WorldBlockImpactPort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.projectile.FuseKind;
import dev.voidcraft.model.projectile.GuidanceMode;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.projectile.PropulsionSpec;
import dev.voidcraft.model.projectile.WarheadSpec;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** The projectile's first physical contact decides both detonation and presentation. */
class ProjectileWorldBlockCollisionTest {

    private static final DimensionKey DIMENSION = ProjectileTestWorld.OVERWORLD;
    private static final ShipKey OWNER = new ShipKey(1L);
    private static final ShipKey TARGET = new ShipKey(2L);
    private static final BlockTypeId STONE = new BlockTypeId("minecraft", "stone");
    private static final LockQualityProvider NO_GUIDANCE =
            (observer, target, tick) -> LockQualityView.of(target, LockQuality.NONE, tick);

    private ProjectileTestWorld world;
    private ShieldSystem shields;
    private DamageEngine damage;
    private ProjectileRegistry projectiles;
    private ProjectileSystem system;
    private TestWorldBlocks terrain;
    private final List<ProjectileImpactEvent> impacts = new ArrayList<>();
    private final List<ProjectileDudEvent> shipDuds = new ArrayList<>();
    private final List<ProjectileWorldDudEvent> worldDuds = new ArrayList<>();

    @ParameterizedTest(name = "clear terrain at Y={1}, tuning {0}")
    @MethodSource("outsideTerrainFlights")
    void everyProjectileFamilyKeepsFlyingWhenTheTerrainPortReportsKnownEmptySpace(
            ProjectileTuning tuning, double altitude) {
        // The actual Fabric classification is covered by WorldTerrainRaycastTest. This is the
        // independent domain half: no family may turn a clear port response into a height death.
        double speed = tuning.propulsion().maxSpeedMetresPerTick()
                / (ProjectileTuning.flakGrade(tuning).isPresent() ? 1.0 : 4.0);
        WorldPoint muzzle = new WorldPoint(0.5, altitude, 0.5);
        projectiles.spawn(DIMENSION, new ProjectileState(new ProjectileKey(1), OWNER, new ComponentKey(1),
                tuning, Optional.empty(), muzzle, new WorldVector(0, speed, 0), 0,
                LockQuality.NONE, ProjectilePhase.IN_FLIGHT, new TickStamp(12_000), 1)).orElseThrow();
        for (long now = 12_000; now < 12_005; now++) {
            assertTrue(tick(now).isEmpty());
            assertTrue(projectiles.get(new ProjectileKey(1)).isAvailable());
        }
        assertTrue(projectiles.get(new ProjectileKey(1)).orElseThrow().position().y() > muzzle.y());
        assertTrue(impacts.isEmpty());
        assertTrue(worldDuds.isEmpty());
        assertTrue(terrain.explosions.isEmpty());
    }

    private static Stream<Arguments> outsideTerrainFlights() {
        List<ProjectileTuning> tunings = new ArrayList<>(List.of(ProjectileTuning.torpedoDefaults(),
                ProjectileTuning.heavyTorpedoDefaults(), ProjectileTuning.missileDefaults()));
        for (ComponentGrade grade : ComponentGrade.values()) {
            tunings.add(ProjectileTuning.nullstarUnguided(grade));
            tunings.add(ProjectileTuning.flak(grade, 1000));
        }
        return tunings.stream().flatMap(tuning -> Stream.of(319.5, 639.5, 46_528.0, -400.0)
                .map(y -> Arguments.of(tuning, y)));
    }

    @Test
    void realShipSweepStillFindsAHullAboveTheOrdinaryTerrainCeiling() {
        world.moveShip(TARGET, new WorldPoint(100, 700, 0));
        ProjectileTuning tuning = new ProjectileTuning(new PropulsionSpec(20, 1, 3000, 2000),
                new WarheadSpec(2000, 4, FuseKind.CONTACT, 0, 0), GuidanceMode.UNGUIDED);
        projectiles.spawn(DIMENSION, new ProjectileState(new ProjectileKey(1), OWNER, new ComponentKey(1),
                tuning, Optional.empty(), new WorldPoint(90, 700.5, 0.5), new WorldVector(20, 0, 0), 0,
                LockQuality.NONE, ProjectilePhase.IN_FLIGHT, new TickStamp(0), 1)).orElseThrow();
        assertEquals(1, tick(1).size());
        assertEquals(1, impacts.size());
        assertFalse(impacts.get(0).worldBlock());
        assertEquals(700.5, impacts.get(0).position().y(), 1e-9);
        assertTrue(worldDuds.isEmpty());
    }

    @Test
    void realShieldSweepStillFindsAFieldAboveTheOrdinaryTerrainCeiling() {
        world.moveShip(TARGET, new WorldPoint(100, 700, 0));
        makeSystem(ship -> ship.equals(TARGET)
                ? Optional.of(new ShieldFieldLookup.Field(
                        ShieldFieldGeometry.standard(), Set.of(ShieldRegion.STARBOARD)))
                : Optional.empty());
        ProjectileTuning tuning = new ProjectileTuning(new PropulsionSpec(40, 1, 3000, 2000),
                new WarheadSpec(2000, 4, FuseKind.CONTACT, 0, 0), GuidanceMode.UNGUIDED);
        projectiles.spawn(DIMENSION, new ProjectileState(new ProjectileKey(1), OWNER, new ComponentKey(1),
                tuning, Optional.empty(), new WorldPoint(60, 700.5, 0.5), new WorldVector(40, 0, 0), 0,
                LockQuality.NONE, ProjectilePhase.IN_FLIGHT, new TickStamp(0), 1)).orElseThrow();
        assertEquals(1, tick(1).size());
        assertEquals(1, impacts.size());
        assertFalse(impacts.get(0).worldBlock());
        assertTrue(impacts.get(0).position().x() < 90.0);
        assertTrue(worldDuds.isEmpty());
    }

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        ComponentRegistry components = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                components, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(
                components, topology, Optional.empty());
        shields = new ShieldSystem(components, Optional.empty());
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                components, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());

        world = new ProjectileTestWorld();
        world.registerShip(OWNER, new WorldPoint(-1000, 0, 0), WorldVector.ZERO);
        world.registerShip(TARGET, new WorldPoint(100, 0, 0), WorldVector.ZERO);
        world.makeSolid(TARGET);
        world.setSolidHalfExtentCells(1);
        damage = new DamageEngine(
                world, world, world, components, shields, shieldPower,
                new MaterialCatalog(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()),
                new BoundedInvalidationQueue(64), Optional.empty());
        projectiles = new ProjectileRegistry();
        terrain = new TestWorldBlocks();
        makeSystem(ShieldFieldLookup.none());
    }

    @Test
    void armedTorpedoExplodesOnTheWorldBlockBeforeTheHull() {
        terrain.solidAt(95.0);
        DamageProvenance attacker = DamageProvenance.automation(new ActorKey(7L), OWNER);
        spawn(90.0, 20, 0, Optional.of(attacker));

        var submitted = tick(1L);

        assertTrue(submitted.isEmpty(), "the terrain blast must not submit a direct hull hit");
        assertEquals(1, terrain.explosions.size());
        assertEquals(new WorldPoint(95.0, 0.5, 0.5), terrain.explosions.get(0).hit().point());
        assertEquals(4, terrain.explosions.get(0).radius());
        assertEquals(2000, terrain.explosions.get(0).energy());
        assertEquals(Optional.of(attacker), terrain.explosions.get(0).provenance());
        assertEquals(1, impacts.size());
        assertEquals(new WorldPoint(95.0, 0.5, 0.5), impacts.get(0).position());
        assertTrue(impacts.get(0).worldBlock());
        assertFalse(projectiles.get(new ProjectileKey(1L)).isAvailable());

        tick(2L);
        assertEquals(1, terrain.explosions.size(), "a consumed round cannot explode twice");
    }

    @Test
    void unarmedTorpedoExplodesOnANearWorldBlock() {
        // 5 m out on its first tick, long before it arms: the arming delay guards only its own hull.
        terrain.solidAt(95.0);
        spawn(90.0, 8, 20, Optional.empty());

        assertTrue(tick(1L).isEmpty());

        assertTrue(worldDuds.isEmpty(), "not a dud");
        assertEquals(1, terrain.explosions.size());
        assertEquals(new WorldPoint(95.0, 0.5, 0.5), terrain.explosions.get(0).hit().point());
        assertEquals(1, impacts.size());
        assertFalse(projectiles.get(new ProjectileKey(1L)).isAvailable());
    }

    @Test
    void anUnarmedTorpedoBesideItsOwnHullIsStillADud() {
        // Rock 2 m off the launcher's hull: a detonation there would catch her in its own blast, which is
        // exactly what the arming delay is for, so the round stops as a dud instead.
        terrain.solidAt(-997.0);
        spawn(-998.5, 8, 20, Optional.empty());

        assertTrue(tick(1L).isEmpty());

        assertEquals(1, worldDuds.size());
        assertTrue(terrain.explosions.isEmpty(), "no blast against her own hull");
        assertFalse(projectiles.get(new ProjectileKey(1L)).isAvailable());
    }

    @Test
    void anUnarmedTorpedoBesideItsOwnShieldBubbleIsStillADud() {
        // Her hull is far behind, but the rock is 2 m outside her own bubble: the blast's shield ingress would
        // charge her own face, so the unarmed round stops as a dud rather than drain her.
        makeSystem(ship -> ship.equals(OWNER)
                ? Optional.of(new ShieldFieldLookup.Field(
                        ShieldFieldGeometry.standard(), Set.of(ShieldRegion.values())))
                : Optional.empty());
        double skin = -1000.0 + dev.voidcraft.model.shield.ShieldBubbleShape.around(ShieldFieldGeometry.standard())
                .radii().x();
        assertTrue(skin + 2.0 > -1000.0 + 10.0, "the rock is well clear of her blocks");
        terrain.solidAt(Math.floor(skin + 2.0));
        spawn(skin + 0.5, 8, 20, Optional.empty());

        assertTrue(tick(1L).isEmpty());

        assertEquals(1, worldDuds.size());
        assertTrue(terrain.explosions.isEmpty(), "no blast against her own shield");
    }

    @Test
    void anUnarmedTorpedoTakesTheNearerOfAWorldBlockAndAHullAtPointBlank() {
        terrain.solidAt(10.0);
        // This tick flies 30 m; the obstruction is only 10 m from launch, nearer than the hull.
        spawn(0.0, 30, 20, Optional.empty());

        assertTrue(tick(1L).isEmpty());

        assertTrue(worldDuds.isEmpty());
        assertEquals(1, terrain.explosions.size());
        assertEquals(new WorldPoint(10.0, 0.5, 0.5), terrain.explosions.get(0).hit().point());
    }

    @Test
    void anUnarmedTorpedoDetonatesOnAForeignHullAtPointBlank() {
        // The foreign hull is 19.5 m away, inside the 24 m clear-arm distance: it still takes the warhead.
        spawn(80.0, 30, 20, Optional.empty());

        var submitted = tick(1L);

        assertTrue(shipDuds.isEmpty(), "not a dud");
        assertEquals(1, submitted.size(), "a BLAST request against the hull it met");
        assertEquals(1, impacts.size());
        assertFalse(projectiles.get(new ProjectileKey(1L)).isAvailable());
    }

    @Test
    void anUnloadedCellStopsEvenAnArmedRoundWithoutExplosion() {
        terrain.unloadedAt(95.0);
        spawn(90.0, 20, 0, Optional.empty());

        assertTrue(tick(1L).isEmpty());

        assertEquals(1, worldDuds.size());
        assertEquals(new WorldPoint(95.0, 0.5, 0.5), worldDuds.get(0).point());
        assertTrue(terrain.explosions.isEmpty());
        assertTrue(impacts.isEmpty());
        assertFalse(projectiles.get(new ProjectileKey(1L)).isAvailable());
    }

    @Test
    void nearerHullWinsBeforeWorldBlock() {
        terrain.solidAt(101.0);
        spawn(90.0, 20, 0, Optional.empty());

        assertEquals(1, tick(1L).size());

        assertTrue(terrain.explosions.isEmpty());
        assertEquals(1, impacts.size());
        assertFalse(impacts.get(0).worldBlock());
        assertEquals(99.5, impacts.get(0).position().x(), 1e-9);
    }

    @Test
    void holdingShieldWinsBeforeWorldBlock() {
        terrain.solidAt(90.0);
        makeSystem(ship -> ship.equals(TARGET)
                ? Optional.of(new ShieldFieldLookup.Field(
                        ShieldFieldGeometry.standard(), Set.of(ShieldRegion.STARBOARD)))
                : Optional.empty());
        spawn(60.0, 40, 0, Optional.empty());

        assertEquals(1, tick(1L).size());

        assertTrue(terrain.explosions.isEmpty());
        assertEquals(1, impacts.size());
        assertFalse(impacts.get(0).worldBlock());
        assertTrue(impacts.get(0).position().x() < 90.0);
    }

    @Test
    void worldBlockBeforeHoldingShieldWins() {
        terrain.solidAt(70.0);
        makeSystem(ship -> ship.equals(TARGET)
                ? Optional.of(new ShieldFieldLookup.Field(
                        ShieldFieldGeometry.standard(), Set.of(ShieldRegion.STARBOARD)))
                : Optional.empty());
        spawn(60.0, 40, 0, Optional.empty());

        assertTrue(tick(1L).isEmpty());

        assertEquals(1, terrain.explosions.size());
        assertEquals(new WorldPoint(70.0, 0.5, 0.5), impacts.get(0).position());
        assertTrue(impacts.get(0).worldBlock());
    }

    private void makeSystem(ShieldFieldLookup fields) {
        system = new ProjectileSystem(projectiles, NO_GUIDANCE, world, world, world,
                damage, world, fields, terrain);
        system.addEffectHook(new ProjectileEffectHook() {
            @Override
            public void onImpact(ProjectileImpactEvent event) {
                impacts.add(event);
            }

            @Override
            public void onDud(ProjectileDudEvent event) {
                shipDuds.add(event);
            }

            @Override
            public void onWorldDud(ProjectileWorldDudEvent event) {
                worldDuds.add(event);
            }
        });
    }

    private void spawn(double startX, int speed, int armDelay, Optional<DamageProvenance> provenance) {
        ProjectileTuning tuning = new ProjectileTuning(
                new PropulsionSpec(speed, 1, 3000, 2000),
                new WarheadSpec(2000, 4, FuseKind.CONTACT, 0, armDelay), GuidanceMode.UNGUIDED);
        projectiles.spawn(DIMENSION, new ProjectileState(
                new ProjectileKey(1L), OWNER, new ComponentKey(1L), tuning, Optional.empty(),
                new WorldPoint(startX, 0.5, 0.5), new WorldVector(speed, 0, 0), 0,
                LockQuality.NONE, ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L,
                provenance)).orElseThrow();
    }

    private List<?> tick(long value) {
        TickStamp at = new TickStamp(value);
        shields.bindActiveFrames(world, world, at);
        damage.beginTick(at);
        return system.tick(DIMENSION, at);
    }

    private static final class TestWorldBlocks implements WorldBlockImpactPort {
        private Double obstacleX;
        private Optional<BlockTypeId> blockType = Optional.of(STONE);
        private final List<Explosion> explosions = new ArrayList<>();

        void solidAt(double x) {
            obstacleX = x;
            blockType = Optional.of(STONE);
        }

        void unloadedAt(double x) {
            obstacleX = x;
            blockType = Optional.empty();
        }

        @Override
        public Optional<Hit> firstHit(DimensionKey dimension, WorldPoint from, WorldPoint to) {
            if (!DIMENSION.equals(dimension) || obstacleX == null
                    || obstacleX < Math.min(from.x(), to.x()) || obstacleX > Math.max(from.x(), to.x())) {
                return Optional.empty();
            }
            double entry = (obstacleX - from.x()) / (to.x() - from.x());
            return Optional.of(new Hit(new WorldPoint(obstacleX, 0.5, 0.5), entry,
                    new BlockCell((int) Math.floor(obstacleX), 0, 0), blockType, blockType.isPresent()));
        }

        @Override
        public boolean breakBlock(DimensionKey dimension, Hit hit, Optional<DamageProvenance> provenance) {
            throw new AssertionError("projectiles must explode or dud, not use an energy weapon's breakBlock");
        }

        @Override
        public void explode(DimensionKey dimension, Hit hit, int blastRadiusCells, int energy,
                Optional<DamageProvenance> provenance) {
            explosions.add(new Explosion(hit, blastRadiusCells, energy, provenance));
        }

        private record Explosion(Hit hit, int radius, int energy, Optional<DamageProvenance> provenance) {
        }
    }
}

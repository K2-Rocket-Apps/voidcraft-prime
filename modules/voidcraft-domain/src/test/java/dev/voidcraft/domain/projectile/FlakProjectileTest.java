package dev.voidcraft.domain.projectile;

import java.util.UUID;
import dev.voidcraft.model.damage.BodyInterception;
import dev.voidcraft.model.damage.PersonnelEffect;
import dev.voidcraft.model.weapon.EntityImpactPort;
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
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.projectile.GuidanceMode;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.FlakTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Issue #716: a flak shell bursts on contact, proximity or its timed fuse, and its burst reaches at most
 * {@link FlakTuning#MAX_BURST_TARGETS} ships through ordinary BLAST requests whose energies never sum
 * past the shell's own.
 */
class FlakProjectileTest {

    private static final DimensionKey DIMENSION = ProjectileTestWorld.OVERWORLD;
    private static final ShipKey OWNER = new ShipKey(1L);
    private static final ShipKey TARGET = new ShipKey(2L);
    private static final BlockTypeId DIRT = new BlockTypeId("minecraft", "dirt");

    private ProjectileTestWorld world;
    private ShieldSystem shields;
    private DamageEngine damage;
    private ProjectileRegistry projectiles;
    private ProjectileSystem system;
    private TestWorldBlocks terrain;
    private final LockQualityProvider guidance =
            (observer, target, tick) -> LockQualityView.of(target, LockQuality.NONE, tick);
    private final List<FlakBurstEvent> bursts = new ArrayList<>();
    private final List<ProjectileImpactEvent> impacts = new ArrayList<>();
    private final List<ProjectileMissEvent> misses = new ArrayList<>();
    private final List<ProjectileDudEvent> duds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        ComponentRegistry components = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                components, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(components, topology, Optional.empty());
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
    }

    @Test
    void contactBurstsOnTheStruckHullOnceWithTheWholeShell() {
        // Light: 12 m/tick, 1 m proximity. Starting 0.4 m short of the hull face, the contact comes
        // before the first proximity sample, so the hull itself fuses the shell.
        spawn(ProjectileTuning.flak(ComponentGrade.LIGHT, 150), new WorldPoint(98.6, 0.5, 0.5), 30, 0L);

        List<?> submitted = tick(21L);

        assertEquals(1, submitted.size(), "one ordinary BLAST request");
        assertEquals(dev.voidcraft.model.shield.ShieldHitSource.FLAK,
                ((dev.voidcraft.model.damage.DamageResult<?>) submitted.get(0)).value()
                        .map(queued -> ((dev.voidcraft.model.damage.QueuedDamage) queued).request().shieldSource())
                        .orElseThrow(), "a flak burst names itself to the shield");
        assertEquals(1, bursts.size());
        FlakBurstEvent burst = bursts.get(0);
        assertEquals(FlakFuseTrigger.CONTACT_HULL, burst.trigger());
        assertEquals(ComponentGrade.LIGHT, burst.grade());
        assertEquals(1, burst.hits().size());
        assertEquals(Optional.of(TARGET), burst.hits().get(0).ship());
        assertTrue(burst.hits().get(0).direct());
        assertEquals(150, burst.hits().get(0).energy());
        assertEquals(1, impacts.size());
        assertFalse(impacts.get(0).worldBlock());
        assertFalse(projectiles.get(new ProjectileKey(1L)).isAvailable(), "the shell is consumed");

        assertTrue(tick(22L).isEmpty(), "a burst shell cannot damage twice");
        assertEquals(1, bursts.size());
    }

    @Test
    void proximityFuseBurstsBesideTheHullAndSplashesWithFalloff() {
        // Standard: 10 m/tick, 2 m proximity, radius 3. The path passes 1.8 m over the hull's top face.
        spawn(ProjectileTuning.flak(ComponentGrade.STANDARD, 200), new WorldPoint(95.0, 3.8, 0.5), 30, 0L);

        List<?> submitted = tick(21L);

        assertEquals(1, bursts.size());
        FlakBurstEvent burst = bursts.get(0);
        assertEquals(FlakFuseTrigger.PROXIMITY, burst.trigger());
        assertEquals(99.0, burst.point().x(), 1e-9, "the first path sample within 2 m of a hull cell");
        assertEquals(1, submitted.size());
        FlakBurstEvent.Hit hit = burst.hits().get(0);
        assertEquals(Optional.of(TARGET), hit.ship());
        assertFalse(hit.direct());
        assertTrue(hit.energy() > 0 && hit.energy() < 300, "a near miss takes less than a hit: " + hit.energy());
        assertEquals(1, impacts.size(), "a burst that reached a hull is a hit, not a miss");
        assertTrue(misses.isEmpty());
    }

    /** Water lying on a hull is not the hull: a shell that passes over it is not near her. */
    @Test
    void waterOnAHullDoesNotFuseAShellThatPassesOverIt() {
        flood();
        // Standard: 2 m proximity. The path passes 1.8 m over the water and 3.8 m over the hull under it.
        spawn(ProjectileTuning.flak(ComponentGrade.STANDARD, 200), new WorldPoint(95.0, 3.8, 0.5), 30, 0L);

        assertTrue(tick(21L).isEmpty());
        assertEquals(List.of(), bursts, "it flies on past her");
    }

    @Test
    void waterOnAHullTakesNoneOfABurstOverIt() {
        flood();
        // Standard: radius 3, by the same path. The fuse runs out over the middle of her.
        spawn(ProjectileTuning.flak(ComponentGrade.STANDARD, 36), new WorldPoint(95.0, 3.8, 0.5), 30, 0L);

        List<?> submitted = tick(21L);

        assertEquals(1, bursts.size());
        assertEquals(FlakFuseTrigger.TIMED, bursts.get(0).trigger());
        assertEquals(List.of(), bursts.get(0).hits(), "no hull of hers is within its burst");
        assertTrue(submitted.isEmpty(), "so nothing is damaged");
    }

    /** The two upper layers of the hull are gone, and the hole is full of water. */
    private void flood() {
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                world.place(new BlockCell(x, 0, z), new BlockTypeId("minecraft", "water"));
                world.place(new BlockCell(x, 1, z), new BlockTypeId("minecraft", "water"));
            }
        }
    }

    @Test
    void timedFuseBurstsExactlyAtItsDistanceAndAnEmptySkyIsAMiss() {
        spawn(ProjectileTuning.flak(ComponentGrade.LIGHT, 40), new WorldPoint(0, 0.5, 500.5), 0, 0L);

        for (long t = 1; t <= 3; t++) {
            assertTrue(tick(t).isEmpty());
            assertTrue(bursts.isEmpty(), "still in flight at tick " + t);
        }
        assertTrue(tick(4L).isEmpty(), "an empty-sky burst damages nothing");

        assertEquals(1, bursts.size());
        FlakBurstEvent burst = bursts.get(0);
        assertEquals(FlakFuseTrigger.TIMED, burst.trigger());
        assertEquals(40.0, burst.point().x(), 1e-9, "cut at the fuse, not at the tick's end (48 m)");
        assertTrue(burst.hits().isEmpty());
        assertEquals(1, misses.size(), "no false hit indicator");
        assertTrue(impacts.isEmpty());
        assertFalse(projectiles.get(new ProjectileKey(1L)).isAvailable());
    }

    @Test
    void timedAirburstOutsideProximityStillSplashesTheNearHull() {
        // Capital: 8 m/tick, 3 m proximity, radius 5. Fuse 35 m from x=60 stops at x=95, 4 m short of
        // the hull face (4.5 m from the nearest cell centre): outside proximity, inside the burst.
        spawn(ProjectileTuning.flak(ComponentGrade.CAPITAL, 35), new WorldPoint(60, 0.5, 0.5), 0, 0L);

        List<?> submitted = List.of();
        for (long t = 1; t <= 5 && bursts.isEmpty(); t++) {
            submitted = tick(t);
        }

        assertEquals(1, bursts.size());
        FlakBurstEvent burst = bursts.get(0);
        assertEquals(FlakFuseTrigger.TIMED, burst.trigger());
        assertEquals(95.0, burst.point().x(), 1e-9);
        assertEquals(1, submitted.size());
        int expected = (int) Math.floor(600 * FlakTuning.of(ComponentGrade.CAPITAL).weight(4.5));
        assertEquals(expected, burst.hits().get(0).energy(), 1);
        assertFalse(burst.hits().get(0).direct());
    }

    @Test
    void crowdedBurstReachesAtMostFourShipsAndNeverMoreThanTheShell() {
        WorldPoint centre = new WorldPoint(0.5, 0.5, 300.5);
        int[][] offsets = {{4, 0, 0}, {0, 4, 0}, {0, -4, 0}, {0, 0, 4}, {0, 0, -4}, {3, 3, 0}};
        for (int i = 0; i < offsets.length; i++) {
            ShipKey ship = new ShipKey(10L + i);
            world.registerShip(ship, new WorldPoint(centre.x() + offsets[i][0] - 0.5,
                    centre.y() + offsets[i][1] - 0.5, centre.z() + offsets[i][2] - 0.5), WorldVector.ZERO);
            world.addSolidShip(ship, 0);
        }
        spawn(ProjectileTuning.flak(ComponentGrade.CAPITAL, 40), new WorldPoint(-39.5, 0.5, 300.5), 0, 0L);

        List<?> submitted = List.of();
        for (long t = 1; t <= 6 && bursts.isEmpty(); t++) {
            submitted = tick(t);
        }

        assertEquals(1, bursts.size());
        FlakBurstEvent burst = bursts.get(0);
        assertEquals(FlakFuseTrigger.TIMED, burst.trigger());
        assertEquals(FlakTuning.MAX_BURST_TARGETS, burst.hits().size(), "bounded to four targets");
        assertEquals(FlakTuning.MAX_BURST_TARGETS, submitted.size());
        assertEquals(FlakTuning.MAX_BURST_TARGETS,
                burst.hits().stream().map(FlakBurstEvent.Hit::ship).distinct().count(), "one request per ship");
        int total = burst.hits().stream().mapToInt(FlakBurstEvent.Hit::energy).sum();
        assertTrue(total <= 600, "the shell's energy is split, never multiplied: " + total);
        assertTrue(total >= 590, "and not lost either: " + total);
        assertTrue(burst.hits().stream().noneMatch(hit -> hit.ship().equals(Optional.of(new ShipKey(15L)))),
                "the farthest ship (4.24 m) is the one left out");
        assertTrue(system.flakCellsSampled() < 2 * FlakTuning.MAX_BURST_TARGETS * 11 * 11 * 11 + 2_000,
                "bounded cell work, was " + system.flakCellsSampled());
    }

    @Test
    void theFiringShipsOwnHullNeverTripsTheProximityFuse() {
        world.addSolidShip(OWNER, 1);
        spawn(ProjectileTuning.flak(ComponentGrade.STANDARD, 200), new WorldPoint(-1004, 3.5, 0.5), 30, 0L);

        assertTrue(tick(21L).isEmpty());

        assertTrue(bursts.isEmpty(), "1.5 m over its own hull, inside 2 m proximity, and still flying");
        assertTrue(projectiles.get(new ProjectileKey(1L)).isAvailable());
    }

    @Test
    void aPointBlankBurstBesideItsOwnHullDoesNotSplashItsLauncher() {
        // Another ship's hull 2 m off her own: the unarmed shell bursts on it, and its splash leaves her alone.
        ShipKey near = new ShipKey(3L);
        world.addSolidShip(OWNER, 1);
        world.registerShip(near, new WorldPoint(-995, 0, 0), WorldVector.ZERO);
        world.addSolidShip(near, 1);
        spawn(ProjectileTuning.flak(ComponentGrade.STANDARD, 200), new WorldPoint(-997.5, 0.5, 0.5), 0, 0L);

        tick(1L);

        assertEquals(1, bursts.size(), "it burst on the hull it met");
        assertTrue(bursts.get(0).hits().stream().anyMatch(hit -> hit.ship().equals(Optional.of(near))));
        assertTrue(bursts.get(0).hits().stream().noneMatch(hit -> hit.ship().equals(Optional.of(OWNER))),
                "and none of it struck the ship that fired it");
    }

    @Test
    void anUnarmedShellThatMeetsAHullBurstsOnIt() {
        spawn(ProjectileTuning.flak(ComponentGrade.LIGHT, 150), new WorldPoint(95.5, 0.5, 0.5), 0, 0L);

        tick(1L);

        assertEquals(1, bursts.size(), "point blank on another ship's hull still bursts");
        assertTrue(duds.isEmpty());
        assertFalse(projectiles.get(new ProjectileKey(1L)).isAvailable());
    }

    @Test
    void groundBurstGivesTheTerrainItsShareThroughTheWorldPort() {
        terrain.solidAt(-500.0);
        spawn(ProjectileTuning.flak(ComponentGrade.LIGHT, 150), new WorldPoint(-501.5, 0.5, 0.5), 30, 0L);

        assertTrue(tick(21L).isEmpty(), "no ship in reach");

        assertEquals(1, bursts.size());
        assertEquals(FlakFuseTrigger.CONTACT_WORLD, bursts.get(0).trigger());
        assertEquals(1, terrain.energies.size());
        assertEquals(150, terrain.energies.get(0));
        assertEquals(1, terrain.preallocated);
        assertTrue(bursts.get(0).hits().get(0).terrain());
        assertTrue(impacts.get(0).worldBlock());
    }

    @Test
    void tuningsAndProbe() {
        ProjectileTuning light = ProjectileTuning.flak(ComponentGrade.LIGHT, 100);
        assertEquals(Optional.of(ComponentGrade.LIGHT), ProjectileTuning.flakGrade(light));
        assertEquals(Optional.of(ComponentGrade.CAPITAL),
                ProjectileTuning.flakGrade(ProjectileTuning.flak(ComponentGrade.CAPITAL, 80)));
        assertEquals(GuidanceMode.UNGUIDED, light.guidanceMode());
        assertEquals(100, light.propulsion().maxRangeMetres());
        assertEquals(24, ProjectileTuning.flak(ComponentGrade.LIGHT, 3).propulsion().maxRangeMetres(),
                "no fuse shorter than the arming distance");
        assertEquals(150, ProjectileTuning.flak(ComponentGrade.LIGHT, 9_999).propulsion().maxRangeMetres());
        assertTrue(ProjectileTuning.flakGrade(ProjectileTuning.heavyTorpedoDefaults()).isEmpty());
        assertTrue(ProjectileTuning.flakGrade(ProjectileTuning.nullstarUnguided(ComponentGrade.LIGHT)).isEmpty());
        assertTrue(ProjectileTuning.nullstarGrade(light).isEmpty());
        assertEquals(ProjectileTuning.flak(ComponentGrade.STANDARD, 200),
                ProjectileTuning.launchedBy(MunitionKind.FLAK, ComponentGrade.STANDARD));
    }

    private EntityImpactPort exposed = EntityImpactPort.none();

    @Test
    void aTimedBurstSharesOneShellWithAnExposedEvaFieldAndItsWearer() {
        var tuning = ProjectileTuning.flak(ComponentGrade.LIGHT, 40);
        int energy = tuning.warhead().energy();
        var debits = new ArrayList<Integer>();
        exposed = new EntityImpactPort() {
            @Override
            public List<BodyHit> bodiesOn(DimensionKey dimension, WorldPoint from, WorldPoint to,
                    PersonnelEffect effect, Optional<UUID> shooter, Optional<DamageProvenance> provenance) {
                return List.of();
            }

            @Override
            public List<BodyHit> splash(DimensionKey dim, WorldPoint centre, double radius,
                    Optional<DamageProvenance> provenance) {
                WorldPoint wearer = centre.plus(new WorldVector(1, 0, 0));
                var field = new BodyInterception.Contact(new UUID(1, 2), centre);
                return List.of(new BodyHit(new BodyInterception.Body(5, .1, 1, Optional.of(field)), centre, wearer),
                        new BodyHit(new BodyInterception.Body(5, .2, energy), wearer));
            }

            @Override
            public boolean strike(DimensionKey dim, long id, int eu, PersonnelEffect effect, WorldPoint from,
                    Optional<DamageProvenance> provenance, boolean shipBeam) {
                throw new AssertionError("Must resolve the field before the wearer");
            }

            @Override
            public boolean commit(DimensionKey dim, BodyInterception.Share share, PersonnelEffect effect,
                    WorldPoint origin, Optional<DamageProvenance> provenance, boolean shipBeam, boolean ax) {
                assertEquals(5, share.body().id());
                debits.add(share.absorbed());
                return true;
            }
        };
        spawn(tuning, new WorldPoint(0, 0.5, 500.5), 0, 0L);
        for (long t = 1; t <= 4; t++) assertTrue(tick(t).isEmpty());
        var flak = dev.voidcraft.model.weapon.FlakTuning.of(ComponentGrade.LIGHT);
        int share = dev.voidcraft.model.weapon.FlakTuning.shares(energy,
                new double[] {flak.weight(.1 * flak.burstRadiusCells())})[0];
        assertEquals(List.of(1, share - 1), debits);
        assertEquals(1, impacts.size());
        assertTrue(misses.isEmpty());
    }

    private void spawn(ProjectileTuning tuning, WorldPoint start, int travelled, long spawnedAt) {
        double speed = tuning.propulsion().maxSpeedMetresPerTick();
        projectiles.spawn(DIMENSION, new ProjectileState(
                new ProjectileKey(1L), OWNER, new ComponentKey(1L), tuning, Optional.empty(),
                start, new WorldVector(speed, 0, 0), travelled,
                LockQuality.NONE, ProjectilePhase.IN_FLIGHT, new TickStamp(spawnedAt), 1L,
                Optional.empty())).orElseThrow();
    }

    private List<?> tick(long value) {
        system = new ProjectileSystem(projectiles, guidance, world, world, world,
                damage, world, ShieldFieldLookup.none(), terrain);
        system.useEntities(exposed);
        system.addEffectHook(new ProjectileEffectHook() {
            @Override
            public void onImpact(ProjectileImpactEvent event) {
                impacts.add(event);
            }

            @Override
            public void onMiss(ProjectileMissEvent event) {
                misses.add(event);
            }

            @Override
            public void onDud(ProjectileDudEvent event) {
                duds.add(event);
            }

            @Override
            public void onFlakBurst(FlakBurstEvent event) {
                bursts.add(event);
            }
        });
        TickStamp at = new TickStamp(value);
        shields.bindActiveFrames(world, world, at);
        damage.beginTick(at);
        return system.tick(DIMENSION, at);
    }

    private static final class TestWorldBlocks implements WorldBlockImpactPort {
        private Double obstacleX;
        private final List<Integer> energies = new ArrayList<>();

        void solidAt(double x) {
            obstacleX = x;
        }

        @Override
        public Optional<Hit> firstHit(DimensionKey dimension, WorldPoint from, WorldPoint to) {
            if (!DIMENSION.equals(dimension) || obstacleX == null
                    || obstacleX < Math.min(from.x(), to.x()) || obstacleX > Math.max(from.x(), to.x())) {
                return Optional.empty();
            }
            double entry = (obstacleX - from.x()) / (to.x() - from.x());
            return Optional.of(new Hit(new WorldPoint(obstacleX, 0.5, 0.5), entry,
                    new BlockCell((int) Math.floor(obstacleX), 0, 0), Optional.of(DIRT), true));
        }

        @Override
        public boolean breakBlock(DimensionKey dimension, Hit hit, Optional<DamageProvenance> provenance) {
            throw new AssertionError("a flak shell must not use an energy weapon's breakBlock");
        }

        private int preallocated;

        @Override
        public void explodeTerrainShare(DimensionKey dimension, Hit hit, int blastRadiusCells, int energy,
                Optional<DamageProvenance> provenance) {
            preallocated++;
            explode(dimension, hit, blastRadiusCells, energy, provenance);
        }

        @Override
        public void explode(DimensionKey dimension, Hit hit, int blastRadiusCells, int energy,
                Optional<DamageProvenance> provenance) {
            energies.add(energy);
        }
    }
}

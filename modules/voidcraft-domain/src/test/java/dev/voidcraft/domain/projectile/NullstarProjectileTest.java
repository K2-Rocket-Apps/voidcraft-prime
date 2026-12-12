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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/*
 * ADR-0174 D6: the 250,000 EU round these cases were written against was the capital round; the owner reduced capital
 * to 100,000 and gave the same round, unchanged, to the strategic class, so the cases follow the round.
 */
/** A Nullstar round hands its budget to the contact hook; it never submits a BLAST request. */
class NullstarProjectileTest {

    private static final DimensionKey DIMENSION = ProjectileTestWorld.OVERWORLD;
    private static final ShipKey OWNER = new ShipKey(1L);
    private static final ShipKey TARGET = new ShipKey(2L);
    private static final ShipKey FAR_TARGET = new ShipKey(3L);
    private static final BlockTypeId DIRT = new BlockTypeId("minecraft", "dirt");

    private ProjectileTestWorld world;
    private ShieldSystem shields;
    private DamageEngine damage;
    private ProjectileRegistry projectiles;
    private ProjectileSystem system;
    private TestWorldBlocks terrain;
    private LockQualityProvider guidance =
            (observer, target, tick) -> LockQualityView.of(target, LockQuality.NONE, tick);
    private final List<Contact> contacts = new ArrayList<>();
    private final List<ProjectileImpactEvent> impacts = new ArrayList<>();
    private final List<ProjectileMissEvent> misses = new ArrayList<>();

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
    void contactCallsHookNotBlastSubmit() {
        DamageProvenance attacker = DamageProvenance.automation(new dev.voidcraft.model.actor.ActorKey(7L), OWNER);
        spawn(ProjectileTuning.nullstarUnguided(ComponentGrade.STRATEGIC), Optional.empty(), 98.0, 0, attacker);

        List<?> submitted = tick(21L);

        assertTrue(submitted.isEmpty(), "a Nullstar never submits its own BLAST request");
        assertEquals(1, contacts.size());
        Contact contact = contacts.get(0);
        assertEquals(ComponentGrade.STRATEGIC, contact.grade());
        assertEquals(250_000, contact.budget());
        assertEquals(Optional.of(TARGET), contact.struck().map(ShipHandle::ship));
        assertEquals(Optional.of(attacker), contact.provenance());
        assertEquals(99.5, contact.impact().x(), 1e-9);
        assertTrue(contact.context().sparedLauncher().isEmpty(), "armed: nothing is spared");
        assertTrue(contact.context().fromInsideField(), "it met her hull with no shield face crossed");
        assertTrue(contact.velocity().x() > 0.0);
        assertEquals(1, impacts.size());
        assertFalse(impacts.get(0).worldBlock());
        assertTrue(terrain.explosions.isEmpty());
        assertFalse(projectiles.get(new ProjectileKey(1L)).isAvailable());

        tick(22L);
        assertEquals(1, contacts.size(), "a consumed round cannot detonate twice");
    }

    @Test
    void groundContactCallsHookWithNoShip() {
        terrain.solidAt(-500.0);
        spawn(ProjectileTuning.nullstarUnguided(ComponentGrade.STANDARD), Optional.empty(), -501.5, 0, null);

        assertTrue(tick(21L).isEmpty());

        assertEquals(1, contacts.size());
        assertEquals(ComponentGrade.STANDARD, contacts.get(0).grade());
        assertEquals(60_000, contacts.get(0).budget());
        assertTrue(contacts.get(0).struck().isEmpty());
        assertEquals(new WorldPoint(-500.0, 0.5, 0.5), contacts.get(0).impact());
        assertTrue(terrain.explosions.isEmpty(), "no vanilla torpedo explosion for a Nullstar");
        assertTrue(impacts.get(0).worldBlock());
    }

    @Test
    void unarmedNullstarAtANearWorldBlockDetonates() {
        terrain.solidAt(-500.0);
        spawn(ProjectileTuning.nullstarUnguided(ComponentGrade.STANDARD), Optional.empty(), -501.5, 0, null);

        tick(1L);

        assertEquals(1, contacts.size(), "a block 1.5 m ahead on the first tick still takes the warhead");
        assertEquals(Optional.of(OWNER), contacts.get(0).context().sparedLauncher(),
                "it went off before it armed, so its wave spares the ship that fired it");
        assertEquals(new WorldPoint(-500.0, 0.5, 0.5), contacts.get(0).impact());
        assertTrue(contacts.get(0).struck().isEmpty());
        assertFalse(projectiles.get(new ProjectileKey(1L)).isAvailable());
    }

    @Test
    void expiryNearSolidDetonatesElseDud() {
        ProjectileTuning light = ProjectileTuning.nullstarUnguided(ComponentGrade.LIGHT);
        terrain.solidAt(-494.0);
        // Light: 3 m/tick, 256 m range. One tick from 255 m flown expires it at -497, 3 cells short of dirt.
        spawn(light, Optional.empty(), -500.0, 255, null);

        tick(30L);

        assertEquals(1, contacts.size());
        assertTrue(contacts.get(0).struck().isEmpty());
        assertEquals(-494.0, contacts.get(0).impact().x(), 1e-9);
        assertTrue(misses.isEmpty());

        contacts.clear();
        terrain.solidAt(-480.0);
        spawn(light, Optional.empty(), -500.0, 255, null);

        tick(31L);

        assertTrue(contacts.isEmpty(), "10 cells from the nearest solid is a dud");
        assertEquals(1, misses.size());
    }

    @Test
    void homingTurnRateIsCapped() {
        world.registerShip(FAR_TARGET, new WorldPoint(0, 0, 300), WorldVector.ZERO);
        guidance = (observer, target, tick) -> LockQualityView.of(target, LockQuality.FULL, tick);
        ProjectileTuning capital = ProjectileTuning.nullstar(ComponentGrade.STRATEGIC);
        spawn(capital, Optional.of(new TargetRef(FAR_TARGET)), 0.0, 0, null);

        tick(1L);

        ProjectileState moved = projectiles.get(new ProjectileKey(1L)).orElseThrow();
        WorldVector v = moved.velocity();
        double degrees = Math.toDegrees(Math.acos(v.x() / v.length()));
        assertTrue(v.z() > 0.0, "it turns toward the lock");
        assertTrue(degrees <= 2.5 + 1e-6, "capital turn capped at 2.5 deg/tick, was " + degrees);
    }

    @Test
    void tuningsCarryTheApprovedBudgetsAndFlight() {
        assertEquals(20_000, ProjectileTuning.nullstar(ComponentGrade.LIGHT).warhead().energy());
        assertEquals(60_000, ProjectileTuning.nullstar(ComponentGrade.STANDARD).warhead().energy());
        assertEquals(250_000, ProjectileTuning.nullstar(ComponentGrade.STRATEGIC).warhead().energy());
        assertEquals(2_500,
                ProjectileTuning.nullstar(ComponentGrade.STRATEGIC).propulsion().maxTurnMilliDegreesPerTick());
        assertEquals(576, ProjectileTuning.nullstar(ComponentGrade.STRATEGIC).propulsion().maxRangeMetres());
        assertEquals(20, ProjectileTuning.nullstar(ComponentGrade.STRATEGIC).warhead().armDelayTicks());
        assertEquals(ProjectileTuning.nullstar(ComponentGrade.LIGHT),
                ProjectileTuning.launchedBy(MunitionKind.NULLSTAR, ComponentGrade.LIGHT));
        assertTrue(ProjectileTuning.nullstarGrade(ProjectileTuning.heavyTorpedoDefaults()).isEmpty());
        assertEquals(MunitionKind.MISSILE.ordinal() + 1, MunitionKind.NULLSTAR.ordinal());
    }

    private void spawn(ProjectileTuning tuning, Optional<TargetRef> target, double startX, int travelled,
            DamageProvenance provenance) {
        projectiles.remove(new ProjectileKey(1L));
        double speed = tuning.propulsion().maxSpeedMetresPerTick();
        projectiles.spawn(DIMENSION, new ProjectileState(
                new ProjectileKey(1L), OWNER, new ComponentKey(1L), tuning, target,
                new WorldPoint(startX, 0.5, 0.5), new WorldVector(speed, 0, 0), travelled,
                LockQuality.NONE, ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L,
                Optional.ofNullable(provenance))).orElseThrow();
    }

    private List<?> tick(long value) {
        system = new ProjectileSystem(projectiles, guidance, world, world, world,
                damage, world, ShieldFieldLookup.none(), terrain);
        system.useNullstarHook(new NullstarContactHook() {
            @Override
            public void onContact(ProjectileKey key, ComponentGrade grade, int budget, DimensionKey dimension,
                    WorldPoint impact, WorldVector velocity, Optional<ShipHandle> struck,
                    Optional<DamageProvenance> provenance, TickStamp tick) {
                onContact(key, grade, budget, dimension, impact, velocity, struck, provenance, tick,
                        NullstarContactHook.Context.ORDINARY);
            }

            @Override
            public void onContact(ProjectileKey key, ComponentGrade grade, int budget, DimensionKey dimension,
                    WorldPoint impact, WorldVector velocity, Optional<ShipHandle> struck,
                    Optional<DamageProvenance> provenance, TickStamp tick, NullstarContactHook.Context context) {
                contacts.add(new Contact(grade, budget, impact, velocity, struck, provenance, context));
            }
        });
        system.addEffectHook(new ProjectileEffectHook() {
            @Override
            public void onImpact(ProjectileImpactEvent event) {
                impacts.add(event);
            }

            @Override
            public void onMiss(ProjectileMissEvent event) {
                misses.add(event);
            }
        });
        TickStamp at = new TickStamp(value);
        shields.bindActiveFrames(world, world, at);
        damage.beginTick(at);
        return system.tick(DIMENSION, at);
    }

    private record Contact(ComponentGrade grade, int budget, WorldPoint impact, WorldVector velocity,
            Optional<ShipHandle> struck, Optional<DamageProvenance> provenance, NullstarContactHook.Context context) {
    }

    private static final class TestWorldBlocks implements WorldBlockImpactPort {
        private Double obstacleX;
        private final List<Hit> explosions = new ArrayList<>();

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
            throw new AssertionError("a Nullstar must not use an energy weapon's breakBlock");
        }

        @Override
        public void explode(DimensionKey dimension, Hit hit, int blastRadiusCells, int energy,
                Optional<DamageProvenance> provenance) {
            explosions.add(hit);
        }
    }
}

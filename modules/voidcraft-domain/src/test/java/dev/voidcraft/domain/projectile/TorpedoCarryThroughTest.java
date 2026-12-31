package dev.voidcraft.domain.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import dev.voidcraft.domain.ship.SegmentCellWalk;
import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.QueuedDamage;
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
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0108 Amendment 2 (the owner's rule, 2026-12-31), the round's half: a torpedo or missile that goes off on a
 * holding face names where its own path meets the hull behind it, so that the damage engine can send what is left
 * there if the face collapses. The target is a 3 m cube of stone at x = 100 (cells -1..1), inside a standard bubble.
 */
class TorpedoCarryThroughTest {

    private static final DimensionKey OVERWORLD = ProjectileTestWorld.OVERWORLD;
    private static final ShipKey OWNER_SHIP = new ShipKey(1L);
    private static final ShipKey TARGET_SHIP = new ShipKey(2L);
    /** The hull's near cell's centre on a path along +x at y = z = 0.5. */
    private static final WorldPoint NEAR_CELL = new WorldPoint(99.5, 0.5, 0.5);
    private static final LockQualityProvider NO_GUIDANCE =
            (observer, target, tick) -> LockQualityView.of(target, LockQuality.NONE, tick);

    private ProjectileTestWorld world;
    private ProjectileRegistry projectiles;
    private ShieldSystem shields;
    private DamageEngine damage;
    private ProjectileSystem system;
    private ShieldFieldGeometry geometry;
    private final List<ProjectileImpactEvent> impacts = new ArrayList<>();

    @BeforeEach
    void setUp() {
        world = new ProjectileTestWorld();
        world.registerShip(OWNER_SHIP, new WorldPoint(-1000, 0, 0), WorldVector.ZERO);
        world.registerShip(TARGET_SHIP, new WorldPoint(100, 0, 0), WorldVector.ZERO);
        world.makeSolid(TARGET_SHIP);
        world.setSolidHalfExtentCells(1);
        build(ShieldFieldGeometry.standard());
    }

    private void build(ShieldFieldGeometry field) {
        geometry = field;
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
        damage = new DamageEngine(
                world, world, world, registry, shields, shieldPower,
                new MaterialCatalog(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()),
                new BoundedInvalidationQueue(64), Optional.empty());
        projectiles = new ProjectileRegistry();
        ShieldFieldLookup holding = ship -> ship.equals(TARGET_SHIP)
                ? Optional.of(new ShieldFieldLookup.Field(field, EnumSet.allOf(ShieldRegion.class)))
                : Optional.empty();
        system = new ProjectileSystem(projectiles, NO_GUIDANCE, world, world, world, damage, world, holding);
        impacts.clear();
        system.addEffectHook(new ProjectileEffectHook() {
            @Override
            public void onImpact(ProjectileImpactEvent event) {
                impacts.add(event);
            }
        });
    }

    @Test
    @DisplayName("a torpedo that goes off on a holding face carries the hull cell its path meets behind it")
    void aTorpedoOnAHoldingFaceCarriesTheHullCellBehindIt() {
        spawn(FuseKind.CONTACT, new WorldPoint(0, 0.5, 0.5), new WorldVector(8, 0, 0));

        DamageRequest request = flyUntilSubmitted(40);

        assertTrue(request.impact().x() < 99.0, "it goes off on the bubble, before the hull: " + request.impact());
        assertEquals(Optional.of(NEAR_CELL), request.carryCentre(),
                "and names the first hull cell on its own path, at that cell's centre");
        assertEquals(1, impacts.size(), "one round, one detonation");
        assertEquals(request.impact(), impacts.get(0).position(),
                "the round's impact, which the shield flash is drawn from, stays at the bubble");
        assertTrue(system.carryCellsSampled() > 0);
    }

    @Test
    @DisplayName("a missile that goes off on a holding face carries the hull cell behind it too")
    void aMissileOnAHoldingFaceCarriesTheHullCellBehindIt() {
        spawn(FuseKind.PROXIMITY, new WorldPoint(0, 0.5, 0.5), new WorldVector(8, 0, 0));

        DamageRequest request = flyUntilSubmitted(40);

        assertEquals(Optional.of(NEAR_CELL), request.carryCentre());
    }

    @Test
    @DisplayName("a round whose path crosses the bubble and misses the hull carries nothing")
    void aNearMissThroughTheBubbleCarriesNothing() {
        // Three metres above a hull whose top is at y = 2, still well inside the standard bubble.
        double y = 3.5;
        ShieldBubbleShape bubble = ShieldBubbleShape.around(geometry);
        assertTrue(bubble.segmentSpan(new ModelPoint(-200, y, 0.5), new ModelPoint(200, y, 0.5)).isPresent(),
                "the path must cross the bubble for this case to mean anything");
        spawn(FuseKind.CONTACT, new WorldPoint(0, y, 0.5), new WorldVector(8, 0, 0));

        DamageRequest request = flyUntilSubmitted(40);

        assertTrue(request.impact().x() < 100.0, "it met the bubble");
        assertEquals(Optional.empty(), request.carryCentre(), "and no hull stood on its path inside it");
        long chord = (long) Math.ceil(2.0 * Math.max(bubble.radii().x(), Math.max(bubble.radii().y(),
                bubble.radii().z())));
        assertTrue(system.carryCellsSampled() <= SegmentCellWalk.cellCapFor(chord),
                "the search stops where the path leaves the bubble: " + system.carryCellsSampled());
    }

    @Test
    @DisplayName("a round that meets the hull with no holding face in the way carries nothing and searches nothing")
    void aHullContactCarriesNothing() {
        ShieldFieldLookup none = ShieldFieldLookup.none();
        system = new ProjectileSystem(projectiles, NO_GUIDANCE, world, world, world, damage, world, none);
        spawn(FuseKind.CONTACT, new WorldPoint(0, 0.5, 0.5), new WorldVector(8, 0, 0));

        DamageRequest request = flyUntilSubmitted(40);

        assertEquals(NEAR_CELL, request.impact(), "it goes off on the hull itself, as before");
        assertEquals(Optional.empty(), request.carryCentre());
        assertEquals(0L, system.carryCellsSampled(), "no tick without a field hit walks anything");
    }

    @Test
    @DisplayName("on a capital bubble the search walks from the skin to the hull and no further")
    void aCapitalBubbleIsSearchedOnlyFromTheSkinToTheHull() {
        // A field box 260 m long: its bubble's tip stands far off a hull that is 3 m across.
        build(new ShieldFieldGeometry(
                ModelPoint.ORIGIN, new ModelVector(260.0, 8.0, 8.0),
                1.0e-6, 8.0, ShieldFieldGeometry.standard().interiorPolicy(),
                ShieldFieldGeometry.standard().outsidePolicy(), ShieldRegion.DEFAULT_TIE_ORDER));
        double tip = ShieldBubbleShape.around(geometry).radii().x();
        assertTrue(tip > 250.0, "the skin stands " + tip + " m from her centre");
        spawn(FuseKind.CONTACT, new WorldPoint(100.0 - tip - 20.0, 0.5, 0.5), new WorldVector(20, 0, 0));

        DamageRequest request = flyUntilSubmitted(60);

        assertEquals(Optional.of(NEAR_CELL), request.carryCentre(), "hundreds of metres in, the hull is still found");
        double skinToHull = NEAR_CELL.x() - request.impact().x();
        assertTrue(system.carryCellsSampled() <= SegmentCellWalk.cellCapFor(skinToHull),
                system.carryCellsSampled() + " cells for " + skinToHull + " m");
    }

    private DamageRequest flyUntilSubmitted(int maxTicks) {
        for (long tick = 1; tick <= maxTicks; tick++) {
            TickStamp now = new TickStamp(tick);
            shields.bindActiveFrames(world, world, now);
            damage.beginTick(now);
            List<DamageResult<QueuedDamage>> results = system.tick(OVERWORLD, now);
            if (!results.isEmpty()) {
                assertEquals(1, results.size());
                return results.get(0).orElseThrow().request();
            }
        }
        throw new AssertionError("no round detonated in " + maxTicks + " ticks; impacts " + impacts);
    }

    private void spawn(FuseKind fuse, WorldPoint at, WorldVector velocity) {
        ProjectileTuning tuning = new ProjectileTuning(
                new PropulsionSpec((int) Math.ceil(velocity.length()), 1, 3000, 2000),
                new WarheadSpec(2000, 4, fuse, fuse == FuseKind.PROXIMITY ? 2 : 0, 0),
                GuidanceMode.UNGUIDED);
        projectiles.spawn(OVERWORLD, new ProjectileState(
                new ProjectileKey(1L), OWNER_SHIP, new ComponentKey(1L), tuning, Optional.empty(),
                at, velocity, 0, LockQuality.NONE, ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L)).orElseThrow();
    }
}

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
import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.ship.ShipSegmentSweep;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamageConfig;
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
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldBoundary;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #108: a round hits what its flight path passes through, not only what sits at an
 * integration step boundary.
 *
 * <p>The target's hull here is a cube three cells on a side ({@code x = -1..1} in model space),
 * centred on world {@code x = 100}, so its solid world extent is {@code [99, 102)} along the line
 * of fire. A round leaving world {@code x = 0} at 8 m/tick samples {@code 96} and then {@code 104}
 * and — with the end-of-tick point sample this issue replaced — never samples a solid cell at all.
 */
class SweptContactFuseTest {

    private static final DimensionKey OVERWORLD = ProjectileTestWorld.OVERWORLD;
    private static final ShipKey OWNER_SHIP = new ShipKey(1L);
    private static final ShipKey TARGET_SHIP = new ShipKey(2L);
    /** The centre of the hull's near cell ({@code x = -1} model), where a swept hit is anchored. */
    private static final double HULL_NEAR_CELL_CENTRE_X = 99.5;
    private static final double HULL_FAR_FACE_X = 102.0;
    private static final LockQualityProvider NO_GUIDANCE =
            (observer, target, tick) -> LockQualityView.of(target, LockQuality.NONE, tick);

    private ShieldSystem shields;
    private ShieldPowerSystem shieldPower;
    private ComponentRegistry registry;
    private DamageEngine damage;
    private ProjectileTestWorld world;
    private ProjectileRegistry projectiles;
    private ProjectileSystem system;
    private final List<ProjectileImpactEvent> impacts = new ArrayList<>();
    private final List<ProjectileDudEvent> duds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        registry = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        shields = new ShieldSystem(registry, Optional.empty());
        shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());

        world = new ProjectileTestWorld();
        world.registerShip(OWNER_SHIP, new WorldPoint(-1000, 0, 0), WorldVector.ZERO);
        world.registerShip(TARGET_SHIP, new WorldPoint(100, 0, 0), WorldVector.ZERO);
        world.makeSolid(TARGET_SHIP);
        world.setSolidHalfExtentCells(1);

        damage = new DamageEngine(
                world, world, world, registry, shields, shieldPower,
                new MaterialCatalog(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()),
                new BoundedInvalidationQueue(64), Optional.empty());
        projectiles = new ProjectileRegistry();
        system = new ProjectileSystem(projectiles, NO_GUIDANCE, world, world, world, damage, world);
        system.addEffectHook(new ProjectileEffectHook() {
            @Override
            public void onImpact(ProjectileImpactEvent event) {
                impacts.add(event);
            }

            @Override
            public void onDud(ProjectileDudEvent event) {
                duds.add(event);
            }
        });
    }

    @Test
    @DisplayName("a torpedo at cruise speed detonates on a three-metre hull it used to step over")
    void cruiseSpeedTorpedoDetonatesOnAThinHull() {
        spawn(1L, 8, 0.0, 0);

        long detonatedOn = flyUntilImpact(40);

        assertEquals(13L, detonatedOn, "8 m/tick from x=0 reaches the hull on the tick from 96 to 104");
        assertEquals(1, impacts.size(), "exactly one detonation");
        WorldPoint impact = impacts.get(0).position();
        assertEquals(HULL_NEAR_CELL_CENTRE_X, impact.x(), 1e-9,
                "the multi-cell rule: the round anchors at the first solid cell in path order, the"
                        + " near cell, not the middle or far layer of the hull");
    }

    @Test
    @DisplayName("every speed and every phase of approach detonates on the same hull, at its near cell")
    void aSpeedAndPhaseSweepAllDetonateAtTheNearFace() {
        long key = 1L;
        for (int speed = 1; speed <= 20; speed++) {
            for (int phaseTenths = 0; phaseTenths < 10 * speed; phaseTenths += 7) {
                setUp();
                spawn(key++, speed, phaseTenths / 10.0, 0);
                flyUntilImpact(400);
                assertEquals(1, impacts.size(),
                        "speed " + speed + " m/tick from x=" + phaseTenths / 10.0 + " must detonate");
                assertEquals(HULL_NEAR_CELL_CENTRE_X, impacts.get(0).position().x(), 1e-9,
                        "speed " + speed + " from x=" + phaseTenths / 10.0 + " must anchor at the near cell");
            }
        }
    }

    @Test
    @DisplayName("an unarmed round that meets another ship's hull stops there as a dud: no warhead, no pass-through")
    void anUnarmedRoundMeetingAHullIsADud() {
        // Arms after 20 ticks or 24 m; at 8 m/tick from x=84 it meets the hull on tick 2, 16 m out,
        // before either. Before ADR-0067 it skipped every contact test and flew straight through the hull.
        spawn(1L, 8, 84.0, 20);

        List<ProjectileState> seen = new ArrayList<>();
        for (long tick = 1; tick <= 30; tick++) {
            tickAll(new TickStamp(tick));
            var live = projectiles.get(new ProjectileKey(1L));
            if (live.isAvailable()) {
                seen.add(live.orElseThrow());
            }
        }

        assertTrue(impacts.isEmpty(), "an unarmed fuse must not detonate");
        assertEquals(1, duds.size(), "the round ended as exactly one dud");
        assertEquals(TARGET_SHIP, duds.get(0).struck(), "on the hull it met");
        assertEquals(HULL_NEAR_CELL_CENTRE_X, duds.get(0).point().x(), 1e-9, "at that hull's near cell");
        assertFalse(projectiles.get(new ProjectileKey(1L)).isAvailable(), "and it is gone, not flying on");
        assertTrue(seen.stream().allMatch(state -> state.position().x() < HULL_FAR_FACE_X),
                "it never flew past the hull");
    }

    @Test
    @DisplayName("a round that has flown 24 m is armed before its delay runs: a near target takes a warhead, not a dud")
    void aRoundArmsOnceItHasFlownClearOfItsTube() {
        // Arms after 20 ticks or 24 m; at 8 m/tick from x=0 it meets the hull on tick 13, about 100 m
        // out — armed by distance long before the delay, where it used to end as a dud.
        spawn(1L, 8, 0.0, 20);

        long detonatedAt = flyUntilImpact(30);

        assertTrue(detonatedAt > 0, "the round detonated on the hull it met");
        assertTrue(duds.isEmpty(), "armed by distance, it is not a dud");
    }

    @Test
    @DisplayName("an unarmed round leaving its own launcher's hull is not a dud: its own ship is never tested")
    void anUnarmedRoundLeavingItsOwnHullFliesOn() {
        // It crosses the whole of its own hull on its second tick, 16 m out, before it arms by distance
        // (24 m) or by delay (20 ticks).
        spawn(1L, 8, 87.0, 20, TARGET_SHIP);

        for (long tick = 1; tick <= 30; tick++) {
            tickAll(new TickStamp(tick));
        }

        assertTrue(impacts.isEmpty(), "no detonation");
        assertTrue(duds.isEmpty(), "no dud against the ship that fired it");
        assertTrue(projectiles.get(new ProjectileKey(1L)).orElseThrow().position().x() > HULL_FAR_FACE_X,
                "it flew on out of its own hull");
    }

    @Test
    @DisplayName("a round that lands exactly inside a cell still detonates there, as the point sample did")
    void aRoundLandingOnACellStillDetonates() {
        // From x=90 at 10 m/tick the first step ends at x=100, inside the hull, exactly where the
        // old end-of-tick sample would also have found it.
        spawn(1L, 10, 90.0, 0);
        long detonatedOn = flyUntilImpact(10);

        assertEquals(1L, detonatedOn);
        assertEquals(HULL_NEAR_CELL_CENTRE_X, impacts.get(0).position().x(), 1e-9);
    }

    @Test
    @DisplayName("a round crossing the field before hull contact is absorbed at the true swept entry")
    void multiTickFieldIngressIsInterceptedBeforeItCanReachHull() {
        // The standard envelope begins at x=84 around this hull. At 8 m/tick the round enters it
        // on the 80 -> 88 step, while hull contact would not happen until the later 96 -> 104
        // step. The physical flight sweep must stop it at the former, not wait and call it
        // internal damage from the latter.
        activateTargetShieldPower();
        ComponentRecord emitter = registry.register(
                        TARGET_SHIP, ShieldEmitterTypes.EMITTER,
                        new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(1, 0, 0)),
                        new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                        Optional.empty(), ComponentCause.FIXTURE, new TickStamp(0L))
                .orElseThrow();
        shields.install(ShieldBankSnapshot.charged(TARGET_SHIP, 10_000.0));
        ShieldBankSnapshot bank = shields.snapshot(TARGET_SHIP).orElseThrow();
        shields.setEmitters(TARGET_SHIP, bank.revision(), ShieldRegion.STARBOARD, List.of(emitter.key()))
                .orElseThrow();
        shields.bindActiveFrames(world, world, new TickStamp(0L));
        ShieldFieldLookup targetField = shields.fieldLookup();
        ShipSegmentSweep.FieldContact entry = ShipSegmentSweep.firstField(
                world, world, targetField, OVERWORLD, new WorldPoint(72, 0.5, 0.5),
                new WorldPoint(80, 0.5, 0.5), ship -> true).orElseThrow();
        assertEquals(ShieldRegion.STARBOARD, entry.region());
        assertTrue(ShieldBoundary.externalCrossing(
                        ShieldFieldGeometry.standard(),
                        world.frameOf(world.resolve(TARGET_SHIP).orElseThrow()).orElseThrow(),
                        new WorldPoint(72, 0.5, 0.5),
                        entry.strikePoint(new WorldPoint(72, 0.5, 0.5), new WorldPoint(80, 0.5, 0.5)))
                .orElseThrow().isPresent(), "the shared boundary accepts the sweep's physical entry");
        system = new ProjectileSystem(projectiles, NO_GUIDANCE, world, world, world, damage, world, targetField);
        system.addEffectHook(new ProjectileEffectHook() {
            @Override
            public void onImpact(ProjectileImpactEvent event) {
                impacts.add(event);
            }
        });
        spawn(1L, 8, 0.0, 0);

        for (long tick = 1; tick <= 20; tick++) {
            tickAndResolve(new TickStamp(tick));
            if (!impacts.isEmpty()) {
                break;
            }
        }

        assertEquals(1, impacts.size(), "the projectile reaches the shield entry exactly once");
        assertTrue(impacts.get(0).position().x() < HULL_NEAR_CELL_CENTRE_X,
                "the hit is at the exterior field before the first hull cell");
        assertTrue(world.sample(world.resolve(TARGET_SHIP).orElseThrow(),
                        new dev.voidcraft.model.space.BlockCell(-1, 0, 0))
                .orElseThrow().solid(), "the holding shield absorbs the explosion before hull mutation");
        assertTrue(shields.lastHit(TARGET_SHIP).isPresent(),
                "the common boundary must commit the swept field hit: " + damage.traces(TARGET_SHIP));
        assertEquals(ShieldRegion.STARBOARD, shields.lastHit(TARGET_SHIP).orElseThrow().region(),
                "the shared boundary must classify the real swept entry face, not a launch chord");
        assertTrue(shields.snapshot(TARGET_SHIP).orElseThrow()
                        .region(ShieldRegion.STARBOARD).charge()
                        < 10_000.0,
                "the actual entering face loses charge");
    }

    @Test
    @DisplayName("a downed nearer field does not hide a later holding shield from the same sweep")
    void laterHoldingFieldWinsPastADownedNearerField() {
        ShipKey downedShip = new ShipKey(3L);
        world.registerShip(downedShip, new WorldPoint(60, 0, 0), WorldVector.ZERO);
        // The line crosses the nearer bubble at y=5 without touching its compact hull. It then
        // reaches the target bubble on the same tick-long segment.
        world.addSolidShip(downedShip, 1);
        ShieldFieldLookup fields = ship -> {
            if (ship.equals(downedShip)) {
                return Optional.of(new ShieldFieldLookup.Field(ShieldFieldGeometry.standard(), Set.of()));
            }
            if (ship.equals(TARGET_SHIP)) {
                return Optional.of(new ShieldFieldLookup.Field(
                        ShieldFieldGeometry.standard(), Set.of(ShieldRegion.STARBOARD)));
            }
            return Optional.empty();
        };

        ShipSegmentSweep.FieldContact contact = ShipSegmentSweep.firstField(
                        world,
                        world,
                        fields,
                        OVERWORLD,
                        new WorldPoint(0, 5, 0.5),
                        new WorldPoint(150, 5, 0.5),
                        ship -> true)
                .orElseThrow();

        assertEquals(TARGET_SHIP, contact.ship().ship(),
                "the empty nearer face is transparent to the later active field");
        assertTrue(contact.holding());
        assertEquals(ShieldRegion.STARBOARD, contact.region());
    }

    @Test
    @DisplayName("a capital shield tip is found using the live bubble extent, beyond the old 48 metre hull margin")
    void capitalBubbleTipBeyondHullMarginIsStillAContact() {
        ShieldFieldGeometry capital = new ShieldFieldGeometry(
                ModelPoint.ORIGIN, new ModelVector(260.0, 8.0, 8.0),
                1.0e-6, 8.0, ShieldFieldGeometry.standard().interiorPolicy(),
                ShieldFieldGeometry.standard().outsidePolicy(), ShieldRegion.DEFAULT_TIE_ORDER);
        double tip = ShieldBubbleShape.around(capital).radii().x();
        double targetX = 100.0;
        ShieldFieldLookup fields = ship -> ship.equals(TARGET_SHIP)
                ? Optional.of(new ShieldFieldLookup.Field(capital, Set.of(ShieldRegion.PORT)))
                : Optional.empty();
        assertTrue(world.activeShips().stream().anyMatch(ship -> ship.ship().equals(TARGET_SHIP)));
        assertTrue(ShieldBubbleShape.around(capital).segmentSpan(
                new ModelPoint(tip + 2.0, 0.0, 0.0),
                new ModelPoint(tip - 2.0, 0.0, 0.0)).isPresent());

        ShipSegmentSweep.FieldContact contact = ShipSegmentSweep.firstField(
                world, world, fields, OVERWORLD,
                new WorldPoint(targetX + tip + 2.0, 0.0, 0.0),
                new WorldPoint(targetX + tip - 2.0, 0.0, 0.0), ship -> true).orElseThrow();

        assertEquals(TARGET_SHIP, contact.ship().ship());
        assertEquals(ShieldRegion.PORT, contact.region());
        assertEquals(0.5, contact.entry(), 1.0e-6);
    }

    @Test
    @DisplayName("an indexed capital bubble tip is found without enumerating active ships per shot")
    void indexedBubbleCandidatesAvoidAnActiveShipScan() {
        activateTargetShieldPower();
        ComponentRecord emitter = registry.register(
                        TARGET_SHIP, ShieldEmitterTypes.EMITTER,
                        new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(1, 0, 0)),
                        new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                        Optional.empty(), ComponentCause.FIXTURE, new TickStamp(0L))
                .orElseThrow();
        ShieldFieldGeometry capital = new ShieldFieldGeometry(
                ModelPoint.ORIGIN, new ModelVector(260.0, 8.0, 8.0),
                1.0e-6, 8.0, ShieldFieldGeometry.standard().interiorPolicy(),
                ShieldFieldGeometry.standard().outsidePolicy(), ShieldRegion.DEFAULT_TIE_ORDER);
        ShieldBankSnapshot bank = ShieldBankSnapshot.charged(TARGET_SHIP, 10_000.0);
        shields.install(new ShieldBankSnapshot(
                bank.ship(), bank.revision(), capital, bank.regions(), bank.colour()));
        bank = shields.snapshot(TARGET_SHIP).orElseThrow();
        shields.setEmitters(TARGET_SHIP, bank.revision(), ShieldRegion.PORT, List.of(emitter.key()))
                .orElseThrow();
        shields.bindActiveFrames(world, world, new TickStamp(0L));
        ShipLocatorPort noEnumeration = new ShipLocatorPort() {
            @Override
            public Set<ShipHandle> activeShips() {
                throw new AssertionError("a shot must query bubble bounds instead of every active ship");
            }

            @Override
            public Optional<ShipHandle> shipManagingChunkAt(DimensionKey dimension, WorldPoint point) {
                return world.shipManagingChunkAt(dimension, point);
            }

            @Override
            public Optional<ShipBlockSite> shipOwningPlacedBlock(DimensionKey dimension, BlockCell placement) {
                return world.shipOwningPlacedBlock(dimension, placement);
            }

            @Override
            public dev.voidcraft.model.fault.ShipResult<List<ShipHandle>> shipsIntersecting(WorldAabb box) {
                return world.shipsIntersecting(box);
            }

            @Override
            public double maxIntersectionEdgeMetres() {
                return world.maxIntersectionEdgeMetres();
            }
        };
        double tip = ShieldBubbleShape.around(capital).radii().x();

        ShipSegmentSweep.FieldContact contact = ShipSegmentSweep.firstField(
                noEnumeration, world, shields.fieldLookup(), OVERWORLD,
                new WorldPoint(100.0 + tip + 2.0, 0, 0),
                new WorldPoint(100.0 + tip - 2.0, 0, 0), ignored -> true).orElseThrow();

        assertEquals(TARGET_SHIP, contact.ship().ship());
        assertEquals(ShieldRegion.PORT, contact.region());

        world.moveShip(TARGET_SHIP, new WorldPoint(200, 0, 0));
        shields.bindActiveFrames(world, world, new TickStamp(1L));
        assertTrue(ShipSegmentSweep.firstField(
                noEnumeration, world, shields.fieldLookup(), OVERWORLD,
                new WorldPoint(100.0 + tip + 2.0, 0, 0),
                new WorldPoint(100.0 + tip - 2.0, 0, 0), ignored -> true).isEmpty(),
                "the previous tick's bounds are no longer queried after the ship moves");
        assertEquals(TARGET_SHIP, ShipSegmentSweep.firstField(
                noEnumeration, world, shields.fieldLookup(), OVERWORLD,
                new WorldPoint(200.0 + tip + 2.0, 0, 0),
                new WorldPoint(200.0 + tip - 2.0, 0, 0), ignored -> true).orElseThrow().ship().ship());
    }

    @Test
    @DisplayName("the same shot picks the same impact point twice")
    void theSweptFuseIsDeterministic() {
        spawn(1L, 13, 0.3, 0);
        flyUntilImpact(40);
        WorldPoint first = impacts.get(0).position();

        setUp();
        spawn(1L, 13, 0.3, 0);
        flyUntilImpact(40);

        assertEquals(first, impacts.get(0).position());
    }

    @Test
    @DisplayName("a round fired after a restart is not refused by the struck ship's restored replay watermark")
    void aRoundAfterARestartStillLands() {
        // Issue #31's live restart run: the target was hit at a high sequence before the restart,
        // and every launch command after it starts counting from 1 again. The round carries that 1.
        DamageState before = new DamageState(DamageRuntimeConfig.defaults());
        before.enqueue(
                new dev.voidcraft.model.damage.DamageRequest(
                        world.resolve(TARGET_SHIP).orElseThrow(), 1L,
                        new WorldPoint(100.5, 0.5, 0.5), new WorldPoint(102.5, 0.5, 0.5),
                        Optional.empty(), 1, 10, dev.voidcraft.model.damage.DamageKind.RAY,
                        dev.voidcraft.model.damage.DamageIngress.PRIMARY, 0, 1, "before-restart", 500L),
                new dev.voidcraft.model.space.ModelPoint(0.5, 0.5, 0.5),
                new dev.voidcraft.model.space.ModelPoint(2.5, 0.5, 0.5),
                Optional.empty(),
                new TickStamp(1L))
                .orElseThrow();
        DamageState restored = new DamageState(DamageRuntimeConfig.defaults());
        restored.install(before.snapshotDirty().get(0));
        rebuildWith(restored);

        spawn(1L, 8, 0.0, 0);
        List<dev.voidcraft.model.damage.DamageResult<dev.voidcraft.model.damage.QueuedDamage>> submitted =
                new ArrayList<>();
        for (long tick = 1; tick <= 40 && submitted.isEmpty(); tick++) {
            shields.bindActiveFrames(world, world, new TickStamp(tick));
            damage.beginTick(new TickStamp(tick));
            submitted.addAll(system.tick(OVERWORLD, new TickStamp(tick)));
        }

        assertEquals(1, submitted.size(), "the round detonated");
        assertTrue(submitted.get(0).isAvailable(),
                "and the damage pipeline accepted it rather than refusing a launch sequence of 1: "
                        + submitted.get(0).fault());
        assertTrue(submitted.get(0).orElseThrow().request().sequence() > 500L);
    }

    @Test
    @DisplayName("a round flying -X meets the hull's other face first")
    void aRoundFlyingTheOtherWayMeetsTheOtherFace() {
        spawn(1L, -8, 200.0, 0);
        flyUntilImpact(40);

        assertEquals(1, impacts.size());
        assertEquals(101.5, impacts.get(0).position().x(), 1e-9,
                "the first solid cell in path order is x=+1, whose centre is world 101.5");
    }

    @Test
    @DisplayName("a hull is found when only the middle of the path lies in its claim")
    void aClaimCrossedMidPathIsFound() {
        // The tick from 96 to 104 starts and ends outside the target's claim ([98, 102]); only the
        // samples between the endpoints see it. An endpoint-only lookup would fly on.
        world.setClaims(point -> Math.abs(point.x() - 100.0) <= 2.0
                ? Optional.of(TARGET_SHIP) : Optional.empty());
        spawn(1L, 8, 0.0, 0);

        assertEquals(13L, flyUntilImpact(40));
        assertEquals(HULL_NEAR_CELL_CENTRE_X, impacts.get(0).position().x(), 1e-9);
    }

    @Test
    @DisplayName("of two hulls on one path, the nearer detonates the round even when the farther is found first")
    void theNearerOfTwoHullsWins() {
        ShipKey farther = new ShipKey(3L);
        world.registerShip(farther, new WorldPoint(105, 0, 0), WorldVector.ZERO);
        world.addSolidShip(farther, 1);
        // Claim is not occupancy: the farther ship's claim covers the start of the path, so it is
        // the first candidate the sampling meets, and the nearer hull is only claimed from x=99 on.
        world.setClaims(point -> Optional.of(point.x() < 99.0 ? farther : TARGET_SHIP));
        spawn(1L, 20, 90.0, 0);

        List<dev.voidcraft.model.damage.DamageResult<dev.voidcraft.model.damage.QueuedDamage>> submitted =
                new ArrayList<>();
        for (long tick = 1; tick <= 5 && submitted.isEmpty(); tick++) {
            shields.bindActiveFrames(world, world, new TickStamp(tick));
            damage.beginTick(new TickStamp(tick));
            submitted.addAll(system.tick(OVERWORLD, new TickStamp(tick)));
        }

        assertEquals(1, submitted.size());
        assertEquals(TARGET_SHIP, submitted.get(0).orElseThrow().request().ship().ship(),
                "the path enters the nearer hull at x=99 and the farther only at x=104");
        assertEquals(HULL_NEAR_CELL_CENTRE_X, impacts.get(0).position().x(), 1e-9);
    }

    private void rebuildWith(DamageState state) {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        ComponentRegistry registry = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        shields = new ShieldSystem(registry, Optional.empty());
        shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
        damage = new DamageEngine(
                world, world, world, registry, shields, shieldPower,
                new MaterialCatalog(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                state, new BoundedInvalidationQueue(64), Optional.empty());
        system = new ProjectileSystem(projectiles, NO_GUIDANCE, world, world, world, damage, world);
    }

    private void spawn(long keyValue, int speed, double startX, int armDelayTicks) {
        spawn(keyValue, speed, startX, armDelayTicks, OWNER_SHIP);
    }

    private void spawn(long keyValue, int speed, double startX, int armDelayTicks, ShipKey owner) {
        ProjectileTuning tuning = new ProjectileTuning(
                new PropulsionSpec(Math.abs(speed), 1, 3000, 2000),
                new WarheadSpec(2000, 4, FuseKind.CONTACT, 0, armDelayTicks),
                GuidanceMode.UNGUIDED);
        projectiles.spawn(OVERWORLD, new ProjectileState(
                new ProjectileKey(keyValue), owner, new ComponentKey(1L), tuning, Optional.empty(),
                new WorldPoint(startX, 0.5, 0.5), new WorldVector(speed, 0, 0), 0, LockQuality.NONE,
                ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L)).orElseThrow();
    }

    private long flyUntilImpact(int maxTicks) {
        for (long tick = 1; tick <= maxTicks; tick++) {
            tickAll(new TickStamp(tick));
            if (!impacts.isEmpty()) {
                return tick;
            }
        }
        return -1L;
    }

    private void tickAll(TickStamp tick) {
        shields.bindActiveFrames(world, world, tick);
        damage.beginTick(tick);
        system.tick(OVERWORLD, tick);
    }

    private void tickAndResolve(TickStamp tick) {
        tickAll(tick);
        assertTrue(damage.pipeline(TARGET_SHIP).isPresent(),
                "the active target must have a damage pipeline through tick " + tick.tick());
        assertTrue(damage.pipeline(TARGET_SHIP).orElseThrow().hull().loaded(),
                "the target hull must stay loaded through tick " + tick.tick());
        assertTrue(shields.boundFrameVersion(world.resolve(TARGET_SHIP).orElseThrow()).isPresent(),
                "the active target must have a shield frame through tick " + tick.tick());
        damage.resolveQueued();
        damage.commitResolved();
    }

    private void activateTargetShieldPower() {
        ShipHandle untracked = world.resolve(TARGET_SHIP).orElseThrow();
        ShipHandle discovered = world.advanceEpoch(TARGET_SHIP);
        shieldPower.onLifecycleTransition(new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(0L)));
        ShipHandle active = world.advanceEpoch(TARGET_SHIP);
        shieldPower.onLifecycleTransition(new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, new TickStamp(0L)));
    }
}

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
import dev.voidcraft.domain.ship.ShieldFieldLookup;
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
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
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
import org.junit.jupiter.api.Test;

/**
 * What the search for the hull behind a struck face costs (ADR-0108 Amendment 2) on a capital ship: 40 missiles on a
 * Cosco-sized bubble in one tick, on this machine, through the fake Ship API (a sample here is a map lookup; a live
 * sample through Valkyrien Skies costs more, so the cells read are the number to carry over).
 *
 * <p>Her hull is an H 523 m long, 266 m wide and 41 m deep inside an extent 101 m deep: a spine along her length and a
 * crossbar across her middle. A path above her deck enters her extent and meets nothing, which is the worst case for
 * the walk. Each line is printed as {@code CARRY-COST}.
 */
class TorpedoCarryCostBenchmarkTest {

    private static final DimensionKey OVERWORLD = ProjectileTestWorld.OVERWORLD;
    private static final ShipKey OWNER_SHIP = new ShipKey(1L);
    private static final ShipKey COSCO = new ShipKey(2L);
    private static final BlockRegion EXTENT = BlockRegion.between(
            new BlockCell(-261, -50, -133), new BlockCell(261, 50, 133));
    private static final ShieldFieldGeometry FIELD = new ShieldFieldGeometry(
            ModelPoint.ORIGIN, new ModelVector(262.0, 51.0, 134.0),
            1.0e-6, 8.0, ShieldFieldGeometry.standard().interiorPolicy(),
            ShieldFieldGeometry.standard().outsidePolicy(), ShieldRegion.DEFAULT_TIE_ORDER);
    private static final int ROUNDS = 40;
    private static final int WARMUP = 8;
    private static final int MEASURED = 30;
    private static final LockQualityProvider NO_GUIDANCE =
            (observer, target, tick) -> LockQualityView.of(target, LockQuality.NONE, tick);

    private static boolean hull(BlockCell cell) {
        return Math.abs(cell.y()) <= 20 && (Math.abs(cell.z()) <= 20 || Math.abs(cell.x()) <= 30);
    }

    /** One round's line: a point on it and its heading, in her cells (her frame is her world position). */
    private record Line(ModelPoint through, ModelVector heading, boolean meetsHer) {
    }

    private static List<Line> mixed() {
        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            ModelVector alongHer = new ModelVector(1, 0, 0);
            ModelVector acrossHer = new ModelVector(0, 0, 1);
            lines.add(new Line(new ModelPoint(0, -15 + 3 * i + 0.5, -12 + 2 * i + 0.5), alongHer, true));
            lines.add(new Line(new ModelPoint(-25 + 5 * i + 0.5, -12 + 2 * i + 0.5, 0), acrossHer, true));
            lines.add(new Line(new ModelPoint(0, 35.5, -100 + 20 * i + 0.5), alongHer, false));
            lines.add(new Line(new ModelPoint(0, 54.5, -60 + 12 * i + 0.5), alongHer, false));
        }
        return lines;
    }

    private static List<Line> worst() {
        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < ROUNDS; i++) {
            lines.add(new Line(new ModelPoint(0, 22.5 + (i % 4) * 7, -120 + 6 * i + 0.5), new ModelVector(1, 0, 0),
                    false));
        }
        return lines;
    }

    /** Forty paths through her bubble that never enter her extent: the tick's cost with no cell walked. */
    private static List<Line> outsideHerExtent() {
        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < ROUNDS; i++) {
            lines.add(new Line(new ModelPoint(0, 54.5 + (i % 4) * 5, -120 + 6 * i + 0.5), new ModelVector(1, 0, 0),
                    false));
        }
        return lines;
    }

    @Test
    void fortyMissilesOnTheCoscosBubbleInOneTick() {
        Measured outside = measure("outside-extent", outsideHerExtent());
        Measured mixed = measure("mixed", mixed());
        Measured worst = measure("worst", worst());
        assertEquals(0, outside.cells, "a path that never enters her extent reads no cell");
        assertEquals(20, mixed.carried, "the twenty that meet her carry, the twenty that miss do not");
        assertEquals(0, mixed.refused, "a mixed salvo fits the tick's budget");
        assertEquals(0, worst.carried, "none of the worst case meets her");
        assertTrue(worst.cells <= ProjectileSystem.CARRY_CELLS_PER_TICK, "the budget holds: " + worst.cells);
    }

    private record Measured(long carried, long cells, long refused, double medianMs, double maxMs,
            double searchMedianMs, double searchMaxMs) {
    }

    private Measured measure(String name, List<Line> lines) {
        ShieldBubbleShape bubble = ShieldBubbleShape.around(FIELD);
        List<Double> times = new ArrayList<>();
        List<Double> searches = new ArrayList<>();
        long cells = 0;
        long carried = 0;
        long refused = 0;
        for (int run = 0; run < WARMUP + MEASURED; run++) {
            ProjectileTestWorld world = new ProjectileTestWorld();
            world.registerShip(OWNER_SHIP, new WorldPoint(-5_000, 0, 0), WorldVector.ZERO);
            world.registerShip(COSCO, new WorldPoint(0, 0, 0), WorldVector.ZERO);
            world.setHullShape(COSCO, new ProjectileTestWorld.HullShape(EXTENT, TorpedoCarryCostBenchmarkTest::hull));
            Rig rig = new Rig(world);
            for (int i = 0; i < lines.size(); i++) {
                Line line = lines.get(i);
                ModelVector d = line.heading();
                ModelPoint a = new ModelPoint(line.through().x() - d.x() * 2_000, line.through().y() - d.y() * 2_000,
                        line.through().z() - d.z() * 2_000);
                ModelPoint b = new ModelPoint(line.through().x() + d.x() * 2_000, line.through().y() + d.y() * 2_000,
                        line.through().z() + d.z() * 2_000);
                double entry = bubble.segmentSpan(a, b).orElseThrow(() -> new AssertionError(
                        "line " + line + " must cross her bubble"))[0];
                double t = entry * 4_000 - 4.0;
                WorldPoint at = new WorldPoint(a.x() + d.x() * t, a.y() + d.y() * t, a.z() + d.z() * t);
                rig.spawn(i + 1, at, new WorldVector(d.x() * 8, d.y() * 8, d.z() * 8));
            }
            TickStamp now = new TickStamp(1L);
            rig.shields.bindActiveFrames(world, world, now);
            rig.damage.beginTick(now);
            long started = System.nanoTime();
            List<DamageResult<QueuedDamage>> results = rig.system.tick(OVERWORLD, now);
            long took = System.nanoTime() - started;
            assertEquals(lines.size(), rig.detonations, name + ": every round went off on her bubble this tick");
            if (run >= WARMUP) {
                times.add(took / 1.0e6);
                searches.add(rig.system.carryNanos() / 1.0e6);
                cells = rig.system.carryCellsSampled();
                carried = rig.carried;
                refused = rig.system.carryBudgetRefusals();
            }
        }
        times.sort(Double::compare);
        searches.sort(Double::compare);
        Measured measured = new Measured(carried, cells, refused, times.get(times.size() / 2),
                times.get(times.size() - 1), searches.get(searches.size() / 2), searches.get(searches.size() - 1));
        System.out.printf("CARRY-COST case=%s rounds=%d carried=%d cellsRead=%d budgetRefusals=%d"
                        + " searchMedianMs=%.3f searchMaxMs=%.3f tickMedianMs=%.3f tickMaxMs=%.3f%n",
                name, lines.size(), measured.carried, measured.cells, measured.refused, measured.searchMedianMs,
                measured.searchMaxMs, measured.medianMs, measured.maxMs);
        return measured;
    }

    /** A fresh registry, engine and projectile system over one world. */
    private static final class Rig {
        final ShieldSystem shields;
        final DamageEngine damage;
        final ProjectileRegistry projectiles = new ProjectileRegistry();
        final ProjectileSystem system;
        int detonations;
        long carried;

        Rig(ProjectileTestWorld world) {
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
            damage.addSubmitObserver((request, tick) -> {
                if (request.carryCentre().isPresent()) {
                    carried++;
                }
            });
            ShieldFieldLookup holding = ship -> ship.equals(COSCO)
                    ? Optional.of(new ShieldFieldLookup.Field(FIELD, EnumSet.allOf(ShieldRegion.class)))
                    : Optional.empty();
            system = new ProjectileSystem(projectiles, NO_GUIDANCE, world, world, world, damage, world, holding);
            system.addEffectHook(new ProjectileEffectHook() {
                @Override
                public void onImpact(ProjectileImpactEvent event) {
                    detonations++;
                }
            });
        }

        void spawn(long key, WorldPoint at, WorldVector velocity) {
            ProjectileTuning tuning = new ProjectileTuning(
                    new PropulsionSpec(8, 1, 3000, 2000),
                    new WarheadSpec(2000, 4, FuseKind.PROXIMITY, 2, 0),
                    GuidanceMode.UNGUIDED);
            projectiles.spawn(OVERWORLD, new ProjectileState(
                    new ProjectileKey(key), OWNER_SHIP, new ComponentKey(key), tuning, Optional.empty(),
                    at, velocity, 0, LockQuality.NONE, ProjectilePhase.IN_FLIGHT, new TickStamp(0L), 1L))
                    .orElseThrow();
        }
    }
}

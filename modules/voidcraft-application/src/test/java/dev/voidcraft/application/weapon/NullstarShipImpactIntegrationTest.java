package dev.voidcraft.application.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.weapon.NullstarDetonationSystem.SplashView;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.DamageBudget;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.weapon.NullstarLedger;
import dev.voidcraft.model.weapon.NullstarLedger.Bucket;
import dev.voidcraft.model.weapon.NullstarTuning;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/*
 * ADR-0174 D6: the 250,000 EU round these cases were written against was the capital round; the owner reduced capital
 * to 100,000 and gave the same round, unchanged, to the strategic class, so the cases follow the round.
 */
/**
 * A Nullstar against ships through the whole production chain: the detonation system, the real damage engine with
 * real shields over the Ship API fake, and the terrain wave scheduler, ticked in the bootstrap's P7/P8 order.
 *
 * <p>The before numbers in the display names are what the same hull took before the fix (one capital round into the
 * unshielded 48x21x80 hull: 460 cells destroyed, 238,859 of 250,000 EU booked to vacuum).
 */
class NullstarShipImpactIntegrationTest {

    private static final WorldPoint HERE = new WorldPoint(5000, 100, 5000);
    private static final ModelPoint PORT_SIDE = new ModelPoint(0.0, 7.5, 40.5);
    private static final int MAX_SINGLE_PLAN = DamageBudget.forTier(DamageTier.S).maxSinglePlan();

    @Test
    @DisplayName("an unshielded capital hull loses its whole radius-16 splash ball, not a ~460-cell hole")
    void unshieldedCapitalHullIsGutted() {
        NullstarShipHarness h = new NullstarShipHarness();
        ShipKey ship = h.addBoxHull(48, 21, 80, NullstarShipHarness.HULL_PLATE, HERE, Rotation.IDENTITY);
        h.beginTick();
        ProjectileKey key = new ProjectileKey(1L);
        h.detonate(key, ComponentGrade.STRATEGIC, h.toWorld(ship, PORT_SIDE),
                h.toWorld(ship, new ModelVector(1.5, 0, 0)), Optional.of(ship));
        Run run = run(h, key);

        int destroyed = h.destroyed(ship);
        assertTrue(destroyed >= 3_500, "destroyed " + destroyed);
        SplashView splash = run.splashes.get(0);
        assertEquals(16, splash.radius());
        assertEquals(splash.bands(), splash.bandsWalked(), "every band of the ball was walked through");
        // The splash is centred on the middle of the hole the corridor punched (x 0..47), not one cell inside it.
        assertEquals(new BlockCell(24, 7, 40), splash.centre());
        // Widespread: most of the destruction is away from the entry point.
        assertTrue(h.destroyedBeyond(ship, PORT_SIDE, 12.0) > destroyed / 2);
        // Nothing beyond the ball and the corridor was touched.
        assertEquals(0, destroyedOutside(h, ship, splash.centre(), 16, PORT_SIDE));
        NullstarLedger.Snapshot s = h.ledger(key).snapshot();
        assertBooks(s);
        long onHull = s.get(Bucket.ARMOR) + s.get(Bucket.INTEGRITY) + s.get(Bucket.INTEGRITY_STOPPED);
        assertTrue(onHull >= 70_000, "EU spent on the hull " + onHull + " (was 11,140)");
        assertEquals(0, s.get(Bucket.DISSIPATED_REFUSED));
        assertTrue(run.maxUnitsPerTick <= MAX_SINGLE_PLAN, "one plan a tick, within the tier's ceiling");
    }

    @Test
    @DisplayName("a face holding more than the round absorbs all of it: no corridor line or splash gets round it")
    void anOverCapacityShieldTakesEverything() {
        NullstarShipHarness h = new NullstarShipHarness();
        ShipKey ship = h.addBoxHull(48, 21, 80, NullstarShipHarness.HULL_PLATE, HERE, Rotation.IDENTITY);
        h.beginTick();
        raiseAllFaces(h, ship, 300_000);
        ProjectileKey key = new ProjectileKey(2L);
        WorldPoint contact = h.contact(ship, h.toWorld(ship, new ModelPoint(-200, 7.5, 40.5)),
                h.toWorld(ship, new ModelPoint(10, 7.5, 40.5)));
        assertTrue(h.world.frameOf(ship).toModel(contact).x() < -10, "the round met the bubble, well off the hull");
        h.detonate(key, ComponentGrade.STRATEGIC, contact, h.toWorld(ship, new ModelVector(1.5, 0, 0)),
                Optional.of(ship));
        run(h, key);

        assertEquals(0, h.destroyed(ship), "before the fix 13 of 25 corridor lines started outside the bubble");
        NullstarLedger.Snapshot s = h.ledger(key).snapshot();
        assertBooks(s);
        assertEquals(250_000, s.get(Bucket.SHIELD));
    }

    @Test
    @DisplayName("a face weaker than the round takes exactly its charge, and only the rest reaches the hull")
    void aWeakerShieldTakesItsChargeFirst() {
        NullstarShipHarness bare = new NullstarShipHarness();
        ShipKey bareShip = bare.addBoxHull(48, 21, 80, NullstarShipHarness.HULL_PLATE, HERE, Rotation.IDENTITY);
        bare.beginTick();
        ProjectileKey bareKey = new ProjectileKey(3L);
        bare.detonate(bareKey, ComponentGrade.STRATEGIC, bare.toWorld(bareShip, PORT_SIDE),
                bare.toWorld(bareShip, new ModelVector(1.5, 0, 0)), Optional.of(bareShip));
        run(bare, bareKey);

        NullstarShipHarness h = new NullstarShipHarness();
        ShipKey ship = h.addBoxHull(48, 21, 80, NullstarShipHarness.HULL_PLATE, HERE, Rotation.IDENTITY);
        h.beginTick();
        raiseAllFaces(h, ship, 50_000);
        ProjectileKey key = new ProjectileKey(4L);
        WorldPoint contact = h.contact(ship, h.toWorld(ship, new ModelPoint(-200, 7.5, 40.5)),
                h.toWorld(ship, new ModelPoint(10, 7.5, 40.5)));
        h.detonate(key, ComponentGrade.STRATEGIC, contact, h.toWorld(ship, new ModelVector(1.5, 0, 0)),
                Optional.of(ship));
        run(h, key);

        NullstarLedger.Snapshot s = h.ledger(key).snapshot();
        assertBooks(s);
        assertEquals(50_000, s.get(Bucket.SHIELD), "the struck face's whole charge, and no other face's");
        assertTrue(h.destroyed(ship) > 1_000, "what got past the collapsed face still guts the hull");
        assertTrue(h.destroyed(ship) <= bare.destroyed(bareShip), "a shield never makes a hit worse");
    }

    @Test
    @DisplayName("a light round on a small hull spends its radial share through the radius-8 ball")
    void lightRoundOnASmallHull() {
        NullstarShipHarness h = new NullstarShipHarness();
        ShipKey ship = h.addBoxHull(20, 12, 40, NullstarShipHarness.HULL_PLATE, HERE, Rotation.IDENTITY);
        h.beginTick();
        ProjectileKey key = new ProjectileKey(5L);
        h.detonate(key, ComponentGrade.LIGHT, h.toWorld(ship, new ModelPoint(0.0, 3.5, 20.5)),
                h.toWorld(ship, new ModelVector(3.0, 0, 0)), Optional.of(ship));
        Run run = run(h, key);

        SplashView splash = run.splashes.get(0);
        assertEquals(8, splash.radius());
        NullstarLedger.Snapshot s = h.ledger(key).snapshot();
        assertBooks(s);
        long onHull = s.get(Bucket.ARMOR) + s.get(Bucket.INTEGRITY) + s.get(Bucket.INTEGRITY_STOPPED);
        assertTrue(onHull > NullstarTuning.of(ComponentGrade.LIGHT).budget() * 6L / 10,
                "a light round spends more than its whole radial share on the hull: " + onHull);
        assertTrue(h.destroyed(ship) >= 400, "destroyed " + h.destroyed(ship));
    }

    @Test
    @DisplayName("a capital round in a large capital-plated hull: distributed damage, one bounded plan a tick")
    void largeCapitalHullStaysWithinTheTickBudget() {
        NullstarShipHarness h = new NullstarShipHarness();
        ShipKey ship = h.addBoxHull(96, 32, 160, NullstarShipHarness.CAPITAL_HULL_PLATE, HERE, Rotation.IDENTITY);
        h.beginTick();
        ProjectileKey key = new ProjectileKey(6L);
        ModelPoint flank = new ModelPoint(0.0, 12.5, 80.5);
        h.detonate(key, ComponentGrade.STRATEGIC, h.toWorld(ship, flank), h.toWorld(ship, new ModelVector(1.5, 0, 0)),
                Optional.of(ship));
        Run run = run(h, key);

        NullstarLedger.Snapshot s = h.ledger(key).snapshot();
        assertBooks(s);
        int destroyed = h.destroyed(ship);
        assertTrue(destroyed >= 3_000, "destroyed " + destroyed);
        assertTrue(run.maxUnitsPerTick <= MAX_SINGLE_PLAN, "units in one tick " + run.maxUnitsPerTick);
        assertTrue(run.ticks <= NullstarTuning.of(ComponentGrade.STRATEGIC).punchPulses()
                + NullstarTuning.of(ComponentGrade.STRATEGIC).maxSplashPulses()
                + NullstarTuning.of(ComponentGrade.STRATEGIC).maxWaveTicks()
                + 4 * NullstarTuning.LEDGER_CLOSE_GRACE_TICKS, "ticks " + run.ticks);
        // The punch reached its full depth (96 cells) and the ball sits on the middle of it.
        assertEquals(48, run.splashes.get(0).centre().x(), 1);
        System.out.println("NULLSTAR large hull: destroyed=" + destroyed + " ticks=" + run.ticks
                + " maxUnitsPerTick=" + run.maxUnitsPerTick + " maxTickMicros=" + run.maxTickNanos / 1_000
                + " ledger=" + s.buckets());
    }

    @Test
    @DisplayName("a hull that moves and turns during the punch is still struck where she was struck")
    void aMovingTurningHullKeepsItsHole() {
        Result still = movingRun(false, false);
        Result moving = movingRun(true, false);
        Result movingWorldFixed = movingRun(true, true);
        assertEquals(still.centre, moving.centre, "the splash ball is centred on the same cell of hers");
        assertTrue(moving.destroyed >= still.destroyed * 9 / 10,
                "moving " + moving.destroyed + " against still " + still.destroyed);
        assertTrue(movingWorldFixed.destroyed < moving.destroyed * 3 / 4,
                "geometry fixed in the world drifts off her: " + movingWorldFixed.destroyed + " against "
                        + moving.destroyed);
    }

    @Test
    @DisplayName("ground fire beside a hull: the wave splashes her through the engine once it can see her")
    void groundFireReachesAShipBesideIt() {
        NullstarShipHarness without = groundScene();
        NullstarShipHarness with = groundScene();
        NullstarShipOccupancy occupancy = new NullstarShipOccupancy(with.world.directory(), with.world.state(),
                with.world.blocks(), () -> with.world.tick().tick());
        with.occupancy = cell -> occupancy.occupying(NullstarShipHarness.SPACE, cell);
        ShipKey shipWithout = without.world.directory().activeShips().iterator().next().ship();
        ShipKey shipWith = with.world.directory().activeShips().iterator().next().ship();
        for (NullstarShipHarness h : List.of(without, with)) {
            h.beginTick();
            h.detonate(new ProjectileKey(7L), ComponentGrade.STRATEGIC, new WorldPoint(5018.5, 99.9, 5000.5),
                    new dev.voidcraft.model.space.WorldVector(0, -1.5, 0), Optional.empty());
            run(h, new ProjectileKey(7L));
            assertBooks(h.ledger(new ProjectileKey(7L)).snapshot());
            assertTrue(h.brokenTerrain.size() >= 1_000, "terrain broken " + h.brokenTerrain.size());
        }
        assertEquals(0, without.destroyed(shipWithout), "without occupancy the wave crossed her as vacuum");
        assertTrue(with.destroyed(shipWith) >= 200, "destroyed " + with.destroyed(shipWith));
        assertTrue(with.ledger(new ProjectileKey(7L)).get(Bucket.INTEGRITY) > 0);
    }

    @Test
    @DisplayName("ground fire with no ship near: the terrain wave is unchanged and clears thousands of soft cells")
    void groundFireAloneStillCraters() {
        NullstarShipHarness h = new NullstarShipHarness();
        for (int x = -40; x <= 40; x++) {
            for (int z = -40; z <= 40; z++) {
                for (int y = 80; y < 100; y++) {
                    h.terrain.put(new BlockCell(5000 + x, y, 5000 + z), NullstarShipHarness.DIRT);
                }
            }
        }
        h.beginTick();
        ProjectileKey key = new ProjectileKey(8L);
        h.detonate(key, ComponentGrade.STRATEGIC, new WorldPoint(5000.5, 99.9, 5000.5),
                new dev.voidcraft.model.space.WorldVector(0, -1.5, 0), Optional.empty());
        run(h, key);
        NullstarLedger.Snapshot s = h.ledger(key).snapshot();
        assertBooks(s);
        assertTrue(h.brokenTerrain.size() >= 50_000, "broken " + h.brokenTerrain.size());
        assertEquals(2L * h.brokenTerrain.size(), s.get(Bucket.TERRAIN), "two EU a dirt cell");
    }

    @Test
    @DisplayName("a banded pulse the engine resolves a tick late still strikes the cells of hers it was aimed at")
    void aDeferredBandedPulseFollowsTheShip() {
        NullstarShipHarness h = new NullstarShipHarness();
        java.util.Map<BlockCell, BlockTypeId> solid = new java.util.LinkedHashMap<>();
        for (int x = 0; x < 9; x++) {
            for (int y = 0; y < 9; y++) {
                for (int z = 0; z < 9; z++) {
                    solid.put(new BlockCell(x, y, z), NullstarShipHarness.HULL_PLATE);
                }
            }
        }
        ShipKey ship = h.addShip(solid, new ModelPoint(4.5, 4.5, 4.5), HERE, Rotation.IDENTITY);
        h.beginTick();
        BlockCell aimed = new BlockCell(4, 4, 4);
        var handle = h.handle(ship);
        var frame = h.world.frameOf(ship);
        // The centre cell's band alone, aimed through her current frame and queued...
        var request = new dev.voidcraft.model.damage.DamageRequest(handle,
                h.engine.boundFrameVersion(handle).orElseThrow(), frame.toWorld(new ModelPoint(0.0, 4.5, 4.5)),
                frame.toWorld(new ModelPoint(-3.0, 4.5, 4.5)), Optional.of(frame.toWorld(new ModelVector(1, 0, 0))),
                500, 500, dev.voidcraft.model.damage.DamageKind.BLAST,
                dev.voidcraft.model.damage.DamageIngress.PRIMARY, 4, 0, "nullstar:test", 1L, Optional.empty(),
                Optional.of(frame.toWorld(new ModelPoint(4.5, 4.5, 4.5))),
                Optional.of(new dev.voidcraft.model.damage.BlastShell(0, 0)));
        assertTrue(h.engine.submit(dev.voidcraft.model.damage.DamageOrigin.SERVER, request).isAvailable());
        // ...and resolved only on the next tick, after she has moved 3 m and turned a quarter.
        h.world.reposition(ship, new WorldPoint(HERE.x() + 3, HERE.y(), HERE.z()),
                Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2));
        h.world.advanceTick();
        h.beginTick();
        h.engine.resolveQueued();
        h.engine.commitResolved();

        java.util.Map<BlockCell, BlockTypeId> now = h.world.placedBlocks(ship);
        assertTrue(now.get(aimed) == null || now.get(aimed).equals(BlockTypeId.AIR), "the aimed cell is gone");
        assertEquals(solid.size() - 1, now.values().stream().filter(t -> !t.equals(BlockTypeId.AIR)).count(),
                "and nothing else: the band was one cell");
    }

    // ---------------------------------------------------------------------------------------------------------

    private record Result(int destroyed, BlockCell centre) {
    }

    private static Result movingRun(boolean moves, boolean worldFixed) {
        NullstarShipHarness h = new NullstarShipHarness(worldFixed);
        ShipKey ship = h.addBoxHull(48, 21, 80, NullstarShipHarness.HULL_PLATE, HERE, Rotation.IDENTITY);
        h.beginTick();
        ProjectileKey key = new ProjectileKey(9L);
        h.detonate(key, ComponentGrade.STRATEGIC, h.toWorld(ship, PORT_SIDE),
                h.toWorld(ship, new ModelVector(1.5, 0, 0)), Optional.of(ship));
        BlockCell centre = null;
        for (int t = 1; t <= 600 && (h.detonations.activeDetonations() > 0 || h.waves.activeWaves() > 0); t++) {
            if (moves) {
                // 1 m/tick along her length and a quarter of a degree of yaw a tick.
                h.world.reposition(ship, new WorldPoint(HERE.x(), HERE.y(), HERE.z() + t),
                        Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(0.25 * t)));
            }
            h.stepTick();
            List<SplashView> views = h.detonations.splashes(key);
            if (!views.isEmpty()) {
                centre = views.get(0).centre();
            }
        }
        assertBooks(h.ledger(key).snapshot());
        return new Result(h.destroyed(ship), centre);
    }

    private static NullstarShipHarness groundScene() {
        NullstarShipHarness h = new NullstarShipHarness();
        for (int x = -30; x <= 30; x++) {
            for (int z = -30; z <= 30; z++) {
                for (int y = 90; y < 100; y++) {
                    h.terrain.put(new BlockCell(5000 + x, y, 5000 + z), NullstarShipHarness.DIRT);
                }
            }
        }
        // A 20x10x30 hull resting on the ground: her keel at y = 100, her side at x = 5010.
        h.addBoxHull(20, 10, 30, NullstarShipHarness.HULL_PLATE, new WorldPoint(5000, 105, 5000), Rotation.IDENTITY);
        return h;
    }

    private static void raiseAllFaces(NullstarShipHarness h, ShipKey ship, double capacity) {
        for (ShieldRegion region : ShieldRegion.values()) {
            h.raiseShield(ship, region, capacity, new BlockCell(10 + region.ordinal(), 1, 10));
        }
        h.beginTick();
    }

    private static void assertBooks(NullstarLedger.Snapshot s) {
        assertTrue(s.balanced(), "pool + inFlight + buckets == budget: " + s);
        assertEquals(0, s.inFlight(), "nothing left in flight at close");
        assertEquals(0, s.pool(), "every EU booked somewhere");
    }

    /** Destroyed cells further than radius + 0.9 from the splash centre and off the corridor's axis. */
    private static int destroyedOutside(
            NullstarShipHarness h, ShipKey ship, BlockCell centre, int radius, ModelPoint contact) {
        int count = 0;
        Map<BlockCell, BlockTypeId> now = h.world.placedBlocks(ship);
        for (BlockCell cell : allCells(ship, h)) {
            BlockTypeId type = now.get(cell);
            if (type != null && !type.equals(BlockTypeId.AIR)) {
                continue;
            }
            double dx = cell.x() - centre.x();
            double dy = cell.y() - centre.y();
            double dz = cell.z() - centre.z();
            boolean inBall = Math.sqrt(dx * dx + dy * dy + dz * dz) <= radius + 0.9;
            double ly = cell.y() + 0.5 - contact.y();
            double lz = cell.z() + 0.5 - contact.z();
            boolean inCorridor = Math.abs(ly) <= 3.0 && Math.abs(lz) <= 3.0;
            if (!inBall && !inCorridor) {
                count++;
            }
        }
        return count;
    }

    private static List<BlockCell> allCells(ShipKey ship, NullstarShipHarness h) {
        return h.initialCells(ship);
    }

    private static final class Run {
        int ticks;
        int maxUnitsPerTick;
        long maxTickNanos;
        List<SplashView> splashes = List.of();
    }

    /** Ticks to close, recording the units committed in each tick and the splash views while they are live. */
    private static Run run(NullstarShipHarness h, ProjectileKey key) {
        Run run = new Run();
        Map<Long, Integer> unitsByTick = new HashMap<>();
        h.engine.addCommitObserver((plan, tick) -> unitsByTick.merge(tick.tick(), plan.mutationUnits(), Integer::sum));
        List<SplashView> last = new ArrayList<>();
        while (h.detonations.activeDetonations() > 0 || h.waves.activeWaves() > 0) {
            assertTrue(run.ticks < 1_000, "still open after 1,000 ticks");
            long start = System.nanoTime();
            h.stepTick();
            run.maxTickNanos = Math.max(run.maxTickNanos, System.nanoTime() - start);
            run.ticks++;
            List<SplashView> views = h.detonations.splashes(key);
            if (!views.isEmpty()) {
                last.clear();
                last.addAll(views);
            }
        }
        run.maxUnitsPerTick = unitsByTick.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        run.splashes = List.copyOf(last);
        return run;
    }
}

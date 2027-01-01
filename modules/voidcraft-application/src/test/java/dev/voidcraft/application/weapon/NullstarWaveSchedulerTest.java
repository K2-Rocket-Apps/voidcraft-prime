package dev.voidcraft.application.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.weapon.NullstarWaveRequest;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.BodyInterception;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.PersonnelCombatTuning;
import dev.voidcraft.model.damage.PersonnelEffect;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.EntityImpactPort;
import dev.voidcraft.model.weapon.NullstarLedger;
import dev.voidcraft.model.weapon.NullstarLedger.Bucket;
import dev.voidcraft.model.weapon.TerrainProbe;
import dev.voidcraft.model.weapon.WorldBlockImpactPort;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class NullstarWaveSchedulerTest {

    /**
     * The 250,000 EU round these cases were written against. ADR-0174 D6 reduced the capital round to 100,000 and
     * gave the 250,000 round, unchanged, to the strategic class, so the cases follow the round.
     */
    private static final ComponentGrade CAPITAL = ComponentGrade.STRATEGIC;
    private static final DimensionKey DIM = new DimensionKey("minecraft", "overworld");
    private static final BlockTypeId DIRT = new BlockTypeId("minecraft", "dirt");
    private static final ShipKey SHIP = new ShipKey(9L);

    /** Solid dirt everywhere unless overridden; broken cells become air. */
    static final class FakeWorld implements WorldBlockImpactPort {
        final Set<BlockCell> broken = new HashSet<>();
        final Set<BlockCell> refuse = new HashSet<>();
        final Set<BlockCell> unloadOnBreak = new HashSet<>();
        Function<BlockCell, Optional<TerrainProbe.Cell>> override = c -> Optional.empty();
        int breaks;
        int probes;
        int breakCalls;

        void beginTick() { breaks = 0; probes = 0; }
        int breaksThisTick() { return breaks; }
        int probesThisTick() { return probes; }

        @Override public TerrainProbe probe(DimensionKey d) {
            return cell -> {
                probes++;
                if (broken.contains(cell)) return new TerrainProbe.Cell(TerrainProbe.Kind.AIR, BlockTypeId.AIR,
                        Optional.empty());
                return override.apply(cell).orElse(new TerrainProbe.Cell(TerrainProbe.Kind.SOLID, DIRT,
                        Optional.empty()));
            };
        }
        @Override public BreakResult breakCells(DimensionKey d, List<BlockCell> cells, Optional<DamageProvenance> p) {
            breakCalls++;
            List<BlockCell> ok = new ArrayList<>(), failed = new ArrayList<>(), unloaded = new ArrayList<>();
            for (BlockCell c : cells) {
                if (refuse.contains(c)) failed.add(c);
                else if (unloadOnBreak.contains(c)) unloaded.add(c);
                else { broken.add(c); ok.add(c); }
            }
            breaks += ok.size();
            return new BreakResult(ok, failed, unloaded);
        }
        @Override public Optional<Hit> firstHit(DimensionKey d, WorldPoint from,
                WorldPoint to) { return Optional.empty(); }
        @Override public boolean breakBlock(DimensionKey d, Hit hit, Optional<DamageProvenance> p) { return false; }
        @Override public void explode(DimensionKey d, Hit hit, int r, int e, Optional<DamageProvenance> p) { }
    }

    static final class FakeEntities implements EntityImpactPort {
        final List<BodyHit> bodies = new ArrayList<>();
        int strikes;
        void add(BodyHit b) { bodies.add(b); }
        int strikes() { return strikes; }
        @Override public List<BodyHit> bodiesOn(DimensionKey d, WorldPoint f, WorldPoint t, PersonnelEffect e,
                Optional<UUID> s, Optional<DamageProvenance> p) { return List.of(); }
        @Override public List<BodyHit> bodiesWithin(DimensionKey d, WorldPoint c, double r, PersonnelEffect e,
                Optional<DamageProvenance> p) { return List.copyOf(bodies); }
        @Override public boolean strike(DimensionKey d, long id, int energy, PersonnelEffect e, WorldPoint from,
                Optional<DamageProvenance> p, boolean ship) { strikes++; return true; }
    }

    static final class MutableHealth implements TickHealthPort {
        double ms = 10;
        void set(double v) { ms = v; }
        @Override public double averageTickMillis() { return ms; }
    }

    private FakeWorld world;
    private FakeEntities entities;
    private MutableHealth health;
    private NullstarWaveScheduler sched;
    private final List<long[]> splashes = new ArrayList<>(); // {tick, eu}
    private final List<NullstarWaveProgress> progress = new ArrayList<>();
    private final List<NullstarWaveEnd> ends = new ArrayList<>();
    private NullstarLedger ledger;
    private long now;
    private long nextKey = 1;

    @BeforeEach void setUp() {
        world = new FakeWorld();
        entities = new FakeEntities();
        health = new MutableHealth();
        sched = new NullstarWaveScheduler(world, entities, ProductionMaterialCatalog.create(), health,
                (key, ship, cell, eu) -> { ledger.submit(eu); splashes.add(new long[] {now, eu}); return true; });
        sched.useListener(new NullstarWaveScheduler.Listener() {
            @Override public void onProgress(NullstarWaveProgress p) { progress.add(p); }
            @Override public void onEnd(NullstarWaveEnd e) { ends.add(e); }
        });
    }

    private NullstarWaveRequest wave(ComponentGrade g, long budget, BlockCell origin) {
        ledger = NullstarLedger.open(budget);
        return new NullstarWaveRequest(new ProjectileKey(nextKey++), g, DIM, origin, budget, ledger, Optional.empty());
    }
    private NullstarWaveRequest wave(ComponentGrade g, long budget) { return wave(g, budget, new BlockCell(0, 64, 0)); }

    private void tick(long i) { now = i; world.beginTick(); sched.tick(new TickStamp(i)); }
    private void run(int n) { for (int i = 1; i <= n; i++) tick(i); }

    private static EntityImpactPort.BodyHit body(double hp) {
        return new EntityImpactPort.BodyHit(new BodyInterception.Body(77L, 0.0, PersonnelCombatTuning.energyFor(hp)),
                new WorldPoint(2, 64, 2));
    }

    @Test void twoCapitalWavesNeverExceedGlobalBreakCap() {
        sched.accept(wave(CAPITAL, 250_000, new BlockCell(0, 64, 0)));
        sched.accept(wave(CAPITAL, 250_000, new BlockCell(10_000, 64, 0)));
        boolean sawFull = false;
        for (int i = 0; i < 200; i++) {
            tick(i);
            assertTrue(world.breaksThisTick() <= 4_096);
            assertTrue(world.probesThisTick() <= 16_384);
            sawFull |= world.breaksThisTick() == 4_096;
        }
        assertTrue(sawFull);
        assertEquals(0, sched.activeWaves());
    }

    @Test void singleCapitalGroundWaveFinishesInAbout62TicksOnDirt() {
        sched.accept(wave(CAPITAL, 250_000));
        int ticks = 0;
        while (sched.activeWaves() > 0 && ticks < 200) tick(++ticks);
        assertTrue(ticks >= 60 && ticks <= 64, "ticks=" + ticks);
        assertEquals(250_000, ledger.get(Bucket.TERRAIN) + ledger.get(Bucket.DISSIPATED_HELD));
        assertTrue(ledger.balanced());
    }

    @Test void adaptiveHalvesAbove40msAndRestoresBelow30ms() {
        sched.accept(wave(CAPITAL, 250_000));
        health.set(41); tick(0); assertEquals(1_024, world.breaksThisTick());
        health.set(29); tick(1); assertEquals(2_048, world.breaksThisTick());
        health.set(35); tick(2); assertEquals(2_048, world.breaksThisTick());
    }

    @Test void failedBreaksAreRefundedAndUnloadedAreSkipped() {
        world.refuse.add(new BlockCell(1, 64, 0));
        world.unloadOnBreak.add(new BlockCell(0, 65, 0));
        sched.accept(wave(CAPITAL, 1_000));
        run(5);
        assertFalse(world.broken.contains(new BlockCell(1, 64, 0)));
        assertFalse(world.broken.contains(new BlockCell(0, 65, 0)));
        assertEquals(2L * world.broken.size(), ledger.get(Bucket.TERRAIN));
        assertTrue(ledger.balanced());
        assertEquals(0, ledger.pool());
    }

    @Test void tickCapDissipatesRemainderAsTickCap() {
        health.set(100);
        sched.accept(wave(CAPITAL, 250_000));
        run(159);
        assertEquals(1, sched.activeWaves());
        tick(160);
        assertEquals(0, sched.activeWaves());
        assertEquals(Bucket.DISSIPATED_TICK_CAP, ends.get(0).reason());
        assertTrue(ledger.get(Bucket.DISSIPATED_TICK_CAP) > 0);
        assertTrue(ledger.balanced());
    }

    @Test void occludedCrewRetainTheirShareUntilTheBoundaryOpens() {
        entities.add(body(20.0));
        sched.useCrewExposure((dimension, from, to) -> false);
        sched.accept(wave(CAPITAL, 250_000));
        run(5);
        assertEquals(0, ledger.get(Bucket.PERSONNEL_RADIAL));
        assertEquals(0, entities.strikes());
        sched.useCrewExposure((dimension, from, to) -> true);
        run(8);
        assertEquals(1, entities.strikes());
        assertEquals(34, ledger.get(Bucket.PERSONNEL_RADIAL));
        assertTrue(ledger.balanced());
    }

    @Test void shortVacuumWaveSweepsBeforeDissipationEvenWhenItEndsBeforeTickFour() {
        world.override = c -> Optional.of(new TerrainProbe.Cell(TerrainProbe.Kind.AIR, BlockTypeId.AIR,
                Optional.empty()));
        entities.add(body(20.0));
        sched.accept(wave(CAPITAL, 250_000));
        tick(1);
        assertEquals(0, sched.activeWaves());
        assertEquals(1, entities.strikes());
        assertEquals(34, ledger.get(Bucket.PERSONNEL_RADIAL));
        assertEquals(250_000 - 34, ledger.get(Bucket.DISSIPATED_VACUUM));
        assertTrue(ledger.balanced());
    }

    @Test void crewSweepEveryFourTicksSpendsCapacityFromPool() {
        entities.add(body(20.0));
        sched.accept(wave(CAPITAL, 250_000));
        run(3);
        assertEquals(0, entities.strikes());
        run(8);
        assertEquals(34, ledger.get(Bucket.PERSONNEL_RADIAL));
        assertEquals(1, entities.strikes());
    }

    @Test void waveTouchingAShipSubmitsOneSplashPerTickFromPool() {
        world.override = c -> c.x() >= 3
                ? Optional.of(new TerrainProbe.Cell(TerrainProbe.Kind.SHIP, DIRT, Optional.of(SHIP)))
                : Optional.empty();
        sched.accept(wave(CAPITAL, 250_000));
        run(6);
        assertFalse(splashes.isEmpty());
        Set<Long> ticks = new HashSet<>();
        for (long[] s : splashes) {
            assertTrue(ticks.add(s[0]), "two splashes at tick " + s[0]);
            assertEquals(10_000, s[1]);
        }
        assertEquals(10_000L * splashes.size(), ledger.inFlight());
        assertTrue(ledger.balanced());
    }

    @Test void aWaveSparesTheLauncherOfARoundThatWentOffBeforeItArmed() {
        world.override = c -> c.x() >= 3
                ? Optional.of(new TerrainProbe.Cell(TerrainProbe.Kind.SHIP, DIRT, Optional.of(SHIP)))
                : Optional.empty();
        ledger = NullstarLedger.open(250_000);
        sched.accept(new NullstarWaveRequest(new ProjectileKey(nextKey++), CAPITAL, DIM, new BlockCell(0, 64, 0),
                250_000, ledger, Optional.empty(), Optional.empty(), Optional.of(SHIP)));
        run(6);
        assertTrue(splashes.isEmpty(), "the ship that fired it is never splashed by its own early wave");
        assertTrue(ledger.balanced());
    }

    @Test void endEventCarriesBalancedLedgerAndCloseMovesInFlightToLate() {
        sched.accept(wave(CAPITAL, 1_000));
        ledger.submit(100); // a pulse still unanswered by the engine
        int t = 0;
        while (sched.activeWaves() > 0 && t < 300) tick(++t);
        assertEquals(1, ends.size());
        NullstarLedger.Snapshot snap = ends.get(0).ledger();
        assertTrue(snap.balanced());
        assertEquals(0, snap.pool());
        assertEquals(100, snap.inFlight());
        for (int i = 1; i <= 40; i++) tick(t + i);
        assertEquals(100, ledger.get(Bucket.DISSIPATED_LATE));
        assertEquals(0, ledger.inFlight());
        assertTrue(ledger.balanced());
    }

    @Test void lateLeftoverReturnedToPoolIsSpentByRunningWave() {
        sched.accept(wave(CAPITAL, 250_000));
        ledger.submit(50_000);
        tick(1);
        long terrainBefore = ledger.get(Bucket.TERRAIN);
        // engine answers: everything passed through, back to the pool
        ledger.settle(new dev.voidcraft.model.damage.EnergyAccount(50_000, 0, 0, 50_000, 0, 0, 50_000, 0, 0, 0), true);
        int t = 1;
        while (sched.activeWaves() > 0 && t < 300) tick(++t);
        assertEquals(250_000, ledger.get(Bucket.TERRAIN) + ledger.get(Bucket.DISSIPATED_HELD));
        assertTrue(terrainBefore > 0);
    }

    @Test void progressEventEveryTwoTicksWithAtMost64Samples() {
        sched.accept(wave(CAPITAL, 250_000));
        run(10);
        assertEquals(5, progress.size());
        for (NullstarWaveProgress p : progress) {
            assertTrue(p.sampled().size() <= 64);
            assertEquals(4_096, p.brokenSinceLast());
        }
        assertTrue(progress.get(4).radius() > progress.get(0).radius());
    }
}

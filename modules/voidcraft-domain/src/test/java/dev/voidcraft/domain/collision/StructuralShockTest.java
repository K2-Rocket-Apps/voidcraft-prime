package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.collision.ContactCrushView.Revision;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.MechanicalCellDamage;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.surface.SurfaceCellState;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageOccupant;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Issue #679 (D3): the structural shock wave's reach, attenuation and budget. */
class StructuralShockTest {
    private static final ShipHandle SHIP = EpisodeFixtures.ship(679);
    private static final Revision REVISION = new Revision(1, 0);
    private static final TickStamp TICK = new TickStamp(40);
    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);
    private static final Sample PLATE = solid("hull_plate");
    private static final Sample RIB = solid("structural_rib");
    private static final Sample ENGINE = solid("main_engine");
    private static final long SHARE = 40_000_000;
    /** Enough to strike an engine five plate cells away without taking its integrity to the floor two away. */
    private static final long MODERATE = 800_000;

    @Test
    void aComponentBehindPlateLosesHealthAndAFartherOneLessAndNoCellIsDestroyed() {
        Hull near = column(PLATE, 2);
        Hull far = column(PLATE, 5);
        var nearResult = near.plan(MODERATE);
        var farResult = far.plan(MODERATE);
        assertEquals(1, nearResult.strikes().size());
        assertEquals(1, farResult.strikes().size());
        var nearStrike = nearResult.strikes().get(0);
        var farStrike = farResult.strikes().get(0);
        assertEquals(2, nearStrike.distance());
        assertEquals(5, farStrike.distance());
        assertFalse(nearStrike.integrity().destroyed());
        assertTrue(lost(nearStrike) > lost(farStrike), "the wave weakens with every cell it crosses");
        assertTrue(nearStrike.components().get(0).healthAfter().current()
                < nearStrike.components().get(0).healthBefore().current());
        assertTrue(nearResult.spent().value() <= MODERATE);
    }

    @Test
    void anAirGapStopsTheWave() {
        Hull gapped = column(PLATE, 6);
        for (int y = 1; y <= 5; y++) {
            gapped.cells.remove(new BlockCell(0, y, 0));
        }
        var result = gapped.plan(SHARE);
        assertTrue(result.strikes().isEmpty());
        assertEquals(0, result.spent().value());
    }

    @Test
    void aRibCarriesTheWaveFurtherThanPlate() {
        Hull plate = column(PLATE, 5);
        Hull rib = column(RIB, 5);
        long viaPlate = lost(plate.plan(MODERATE).strikes().get(0));
        long viaRib = lost(rib.plan(MODERATE).strikes().get(0));
        assertTrue(viaRib > viaPlate, "rib " + viaRib + " vs plate " + viaPlate);
    }

    @Test
    void neverTakesTheLastPointAndStrikesAtMostTheCap() {
        Hull hull = column(PLATE, 1);
        var huge = hull.plan(Long.MAX_VALUE / 4_000);
        var strike = huge.strikes().get(0);
        assertEquals(1, strike.integrity().after());
        assertFalse(strike.integrity().destroyed());
        Hull many = new Hull();
        for (int x = -6; x <= 6; x++) {
            many.cells.put(new BlockCell(x, 0, 0), PLATE);
            many.cells.put(new BlockCell(x, 1, 0), ENGINE);
            many.occupants.put(new BlockCell(x, 1, 0), new ComponentKey(100 + x));
        }
        var capped = many.plan(SHARE * 10);
        assertTrue(capped.strikes().size() <= StructuralShock.MAX_STRIKES);
    }

    @Test
    void theBudgetReconcilesAndTheWaveIsDeterministicForRandomHulls() {
        Random random = new Random(679);
        for (int trial = 0; trial < 200; trial++) {
            Hull hull = new Hull();
            List<BlockCell> seeds = new ArrayList<>();
            for (int x = -3; x <= 3; x++) {
                for (int y = 0; y <= 5; y++) {
                    for (int z = -3; z <= 3; z++) {
                        int roll = random.nextInt(10);
                        BlockCell cell = new BlockCell(x, y, z);
                        if (roll < 5) {
                            hull.cells.put(cell, random.nextBoolean() ? PLATE : RIB);
                        } else if (roll < 6) {
                            hull.cells.put(cell, ENGINE);
                            hull.occupants.put(cell, new ComponentKey(1_000 + x * 100 + y * 10 + z));
                        }
                        if (y == 0 && random.nextInt(4) == 0) {
                            seeds.add(cell);
                        }
                    }
                }
            }
            long share = 1 + random.nextLong(SHARE);
            var first = StructuralShock.plan(hull, hull.mechanical, SHIP, REVISION, seeds, share, TICK);
            List<BlockCell> reversed = new ArrayList<>(seeds);
            java.util.Collections.reverse(reversed);
            var again = StructuralShock.plan(hull, hull.mechanical, SHIP, REVISION, reversed, share, TICK);
            assertEquals(first, again, "seed order changes nothing");
            long sum = first.strikes().stream().mapToLong(s -> s.work().value()).sum();
            assertEquals(first.spent().value(), sum);
            assertTrue(sum <= share, "spent " + sum + " of " + share);
            assertTrue(first.visited() <= StructuralShock.MAX_CELLS);
            first.strikes().forEach(s -> assertTrue(s.distance() <= StructuralShock.MAX_RADIUS));
        }
    }

    @Test
    void aZeroShareStrikesNothing() {
        assertEquals(StructuralShock.Result.NONE, column(PLATE, 1).plan(0));
    }

    private static long lost(StructuralShock.Strike strike) {
        return strike.integrity().before() - strike.integrity().after();
    }

    /** A plate keel cell at the origin, {@code length - 1} cells of {@code body} above it, an engine at the top. */
    private static Hull column(Sample body, int length) {
        Hull hull = new Hull();
        hull.cells.put(ORIGIN, PLATE);
        for (int y = 1; y < length; y++) {
            hull.cells.put(new BlockCell(0, y, 0), body);
        }
        BlockCell engine = new BlockCell(0, length, 0);
        hull.cells.put(engine, ENGINE);
        hull.occupants.put(engine, new ComponentKey(7));
        return hull;
    }

    private static Sample solid(String path) {
        return new Sample(new BlockTypeId("voidcraft", path), true, 2, 6);
    }

    private static final class Hull implements ContactCrushView {
        final Map<BlockCell, Sample> cells = new HashMap<>();
        final Map<BlockCell, ComponentKey> occupants = new HashMap<>();
        final MechanicalCellDamage mechanical = new MechanicalCellDamage(
                new MechanicalMaterialCatalog(new ComponentDiscoveryCatalog()), ProductionMaterialCatalog.create(),
                new DamageState(DamageRuntimeConfig.defaults()));

        StructuralShock.Result plan(long share) {
            return StructuralShock.plan(this, mechanical, SHIP, REVISION, List.of(ORIGIN), share, TICK);
        }

        @Override
        public ShipResult<Revision> revision(ShipHandle ship) {
            return ShipResult.of(REVISION);
        }

        @Override
        public ShipResult<Cell> sample(ShipHandle ship, Revision revision, BlockCell cell, TickStamp tick) {
            Sample material = cells.getOrDefault(cell, Sample.EMPTY);
            SurfaceCellState surface = material.contact() ? SurfaceCellState.INTERIOR : SurfaceCellState.EMPTY;
            ComponentKey key = occupants.get(cell);
            List<DamageOccupant> here = key == null ? List.of()
                    : List.of(new DamageOccupant(key, cell, new ComponentHealth(1_000, 1_000)));
            return ShipResult.of(new Cell(surface, material, false, here));
        }
    }
}

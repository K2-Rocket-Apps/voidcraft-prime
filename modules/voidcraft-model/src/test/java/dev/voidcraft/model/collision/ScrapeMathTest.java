package dev.voidcraft.model.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import org.junit.jupiter.api.Test;

class ScrapeMathTest {
    @Test
    void incidenceSplitsTheEnergyBetweenCrushAndSlide() {
        assertEquals(1.0, ScrapeMath.split(0).normal(), 1e-12);
        assertEquals(0.75, ScrapeMath.split(30).normal(), 1e-12);
        assertEquals(0.25, ScrapeMath.split(60).normal(), 1e-12);
        assertEquals(0.0, ScrapeMath.split(90).normal(), 0);
        assertEquals(1.0, ScrapeMath.split(90).sliding(), 0);
        for (int degrees = 0; degrees <= 90; degrees += 5) {
            var split = ScrapeMath.split(degrees);
            assertEquals(1.0, split.normal() + split.sliding(), 1e-12);
        }
    }

    @Test
    void noSlipNoWork() {
        assertEquals(0, ScrapeMath.slideWork(0.5, 1e6, 0, 0.05, 1e9));
        assertEquals(0, ScrapeMath.slideWork(0.5, 1e6, ScrapeMath.STATIC_SLIP / 2, 0.05, 1e9));
        assertEquals(0, ScrapeMath.slideWork(0.5, 1e6, 30, 0.05, 0), "nothing measurably lost, nothing credited");
    }

    @Test
    void slideWorkIsFrictionTimesNormalTimesSlipCappedByMeasuredLoss() {
        assertEquals(750_000, ScrapeMath.slideWork(0.5, 1e6, 30, 0.05, 1e9));
        assertEquals(1234, ScrapeMath.slideWork(0.5, 1e6, 30, 0.05, 1234.9));
    }

    @Test
    void theSofterSurfaceWearsMoreAndARigidOneNothing() {
        var plate = profile("hull_plate", 180_000);
        var armor = profile("capital_armor", 2_300_000);
        long[] split = ScrapeMath.share(1_000_000, plate, armor);
        assertEquals(1_000_000, split[0] + split[1]);
        assertTrue(split[0] > split[1], "plate " + split[0] + " armor " + split[1]);
        long[] rigid = ScrapeMath.share(1_000, plate, null);
        assertEquals(1_000, rigid[0]);
        assertEquals(0, rigid[1]);
    }

    private static MechanicalMaterialProfile profile(String name, long shearPa) {
        return new MechanicalMaterialProfile(new dev.voidcraft.model.damage.MaterialId("voidcraft", name),
                shearPa * 4, shearPa * 3, shearPa, new Joules(4_000_000), new Joules(1_600_000), 4500,
                new MechanicalMaterialProfile.DeformationStages(25, 60));
    }

    @Test
    void aGrazeLeavesALongNarrowTrackInOrderOfTravel() {
        var cells = ScrapeMath.track(new double[] {0.5, 0.5, 0.5}, new double[] {20.5, 0.5, 0.5}, 0.5,
                new double[] {0, 0, 1}, 1000);
        assertEquals(new BlockCell(1, 0, 0), cells.get(0));
        int minX = cells.stream().mapToInt(BlockCell::x).min().orElseThrow();
        int maxX = cells.stream().mapToInt(BlockCell::x).max().orElseThrow();
        int minZ = cells.stream().mapToInt(BlockCell::z).min().orElseThrow();
        int maxZ = cells.stream().mapToInt(BlockCell::z).max().orElseThrow();
        assertEquals(19, maxX - minX, "the track spans every cell entered: 1 to 20");
        assertTrue(maxZ - minZ <= 1, "and stays narrow");
        int previous = Integer.MIN_VALUE;
        for (BlockCell cell : cells) {
            assertTrue(cell.x() >= previous, "first touched first");
            previous = cell.x();
        }
        assertEquals(cells, ScrapeMath.track(new double[] {0.5, 0.5, 0.5}, new double[] {20.5, 0.5, 0.5}, 0.5,
                new double[] {0, 0, 1}, 1000), "deterministic");
        assertEquals(5, ScrapeMath.track(new double[] {0.5, 0.5, 0.5}, new double[] {20.5, 0.5, 0.5}, 0.5,
                new double[] {0, 0, 1}, 5).size(), "bounded");
    }
}

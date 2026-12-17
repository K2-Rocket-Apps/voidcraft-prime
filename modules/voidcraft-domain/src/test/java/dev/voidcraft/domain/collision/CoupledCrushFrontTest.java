package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CoupledCrushFront.Layer;
import dev.voidcraft.domain.collision.CoupledCrushFront.Split;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class CoupledCrushFrontTest {
    private static final long PLATE = 250_000_000L;
    private static final long ARMOR = 900_000_000L;

    private static List<Layer> stack(long yieldPa, long work, int depth) {
        List<Layer> out = new ArrayList<>();
        for (int i = 0; i < depth; i++) {
            out.add(new Layer(yieldPa, work));
        }
        return out;
    }

    @Test
    void equalMaterialsSplitEvenlyToTheJoule() {
        Split even = CoupledCrushFront.split(stack(PLATE, 10_000, 5), stack(PLATE, 10_000, 5), 30_000, 1e9);
        assertEquals(15_000, even.toA());
        assertEquals(15_000, even.toB());
        assertEquals(0, even.retained());
        Split odd = CoupledCrushFront.split(stack(PLATE, 10_000, 5), stack(PLATE, 10_000, 5), 30_001, 1e9);
        assertEquals(30_001, odd.toA() + odd.toB());
        assertTrue(Math.abs(odd.toA() - odd.toB()) <= 1);
    }

    @Test
    void aRigidSideSendsEveryJouleToTheSoftSide() {
        // The contact pressure yields plate but not armor: armor is rigid here.
        Split split = CoupledCrushFront.split(stack(PLATE, 10_000, 5), stack(ARMOR, 10_000, 5), 25_000, 5e8);
        assertEquals(25_000, split.toA());
        assertEquals(0, split.toB());
        Split mirrored = CoupledCrushFront.split(stack(ARMOR, 10_000, 5), stack(PLATE, 10_000, 5), 25_000, 5e8);
        assertEquals(0, mirrored.toA());
        assertEquals(25_000, mirrored.toB());
    }

    @Test
    void theWeakerFrontCrushesFirstThenTheArmourBehindIt() {
        // A: one plate layer over armor. B: armor. Pressure yields both.
        List<Layer> a = List.of(new Layer(PLATE, 4_000), new Layer(ARMOR, 10_000));
        Split split = CoupledCrushFront.split(a, stack(ARMOR, 10_000, 3), 14_000, 2e9);
        // 4,000 crushes A's plate, then armor meets armor and the remaining 10,000 splits evenly.
        assertEquals(4_000 + 5_000, split.toA());
        assertEquals(5_000, split.toB());
    }

    @Test
    void belowBothYieldsNothingDeforms() {
        Split split = CoupledCrushFront.split(stack(PLATE, 10_000, 2), stack(ARMOR, 10_000, 2), 9_000, 1e6);
        assertEquals(0, split.toA() + split.toB());
        assertEquals(9_000, split.retained());
        assertEquals("neither front yields", split.why());
    }

    @Test
    void aHullPassedThroughRetainsTheRest() {
        Split split = CoupledCrushFront.split(stack(PLATE, 1_000, 2), stack(ARMOR, 1_000, 2), 9_000, 5e8);
        assertEquals(2_000, split.toA());
        assertEquals(7_000, split.retained());
    }

    @Test
    void neverCreatesOrLosesAJoule() {
        Random random = new Random(669);
        for (int run = 0; run < 5_000; run++) {
            List<Layer> a = randomStack(random);
            List<Layer> b = randomStack(random);
            long budget = random.nextInt(200_000);
            double pressure = random.nextDouble() * 2e9;
            Split split = CoupledCrushFront.split(a, b, budget, pressure);
            assertEquals(budget, split.total(), "run " + run);
            long workA = a.stream().mapToLong(Layer::workJoules).sum();
            long workB = b.stream().mapToLong(Layer::workJoules).sum();
            assertTrue(split.toA() <= workA && split.toB() <= workB, "run " + run);
        }
    }

    @Test
    void theSplitDependsOnMaterialNotOnWhoIsA() {
        Random random = new Random(42);
        for (int run = 0; run < 1_000; run++) {
            List<Layer> a = randomStack(random);
            List<Layer> b = randomStack(random);
            long budget = random.nextInt(100_000);
            double pressure = random.nextDouble() * 2e9;
            Split ab = CoupledCrushFront.split(a, b, budget, pressure);
            Split ba = CoupledCrushFront.split(b, a, budget, pressure);
            assertTrue(Math.abs(ab.toA() - ba.toB()) <= 1 + a.size() + b.size(), "run " + run);
            assertTrue(Math.abs(ab.toB() - ba.toA()) <= 1 + a.size() + b.size(), "run " + run);
        }
    }

    @Test
    void spreadingLoadCanYieldTheOpposingNarrowArmouredFace() {
        // Endeavour / Endeavour 5, removal8 tick 1285. Both patches started at the pressure ceiling.
        var upper = stack(320_000, 42_599_998, 1);
        var lower = stack(3_500_000, 96_000_000, 1);
        long budget = 1_499_202_822;
        double wide = 121_493_767.17152004;
        double narrow = 2e9;
        Split split = CoupledCrushFront.split(upper, lower, budget, wide, narrow);
        assertEquals(96_000_000, split.toB());
        assertEquals(0, split.toA());
        assertEquals(budget - split.toB(), split.retained());
        Split mirror = CoupledCrushFront.split(lower, upper, budget, narrow, wide);
        assertEquals(split.toB(), mirror.toA());
        assertEquals(split.toA(), mirror.toB());
        assertEquals(split.retained(), mirror.retained());
        assertEquals(0, CoupledCrushFront.split(upper, lower, budget, narrow, narrow).toB());
    }

    @Test
    void eachLoadedFaceUsesItsOwnPressureAndCannotYieldTheUnloadedSide() {
        var plate = stack(PLATE, 10_000, 1);
        var armour = stack(ARMOR, 10_000, 1);
        Split one = CoupledCrushFront.split(plate, armour, 4_000, 0, 1e9);
        assertEquals(4_000, one.toB());
        assertEquals(0, one.toA());
        assertEquals(0, CoupledCrushFront.split(plate, armour, 4_000, 5e8, 8e8).toB());
        assertEquals(4_000, CoupledCrushFront.split(plate, armour, 4_000, 0, 0).retained());
        Split sameLoadRatio = CoupledCrushFront.split(plate, armour, 4_000, 5e8, 1.8e9);
        assertEquals(2_000, sameLoadRatio.toA());
        assertEquals(2_000, sameLoadRatio.toB());
    }

    @Test
    void unequalPressureConservesWorkAndMirrorsAcrossStacks() {
        Random random = new Random(1006);
        for (int run = 0; run < 5_000; run++) {
            var a = randomStack(random);
            var b = randomStack(random);
            long budget = random.nextInt(200_000);
            double pa = random.nextDouble() * 2e9;
            double pb = random.nextDouble() * 2e9;
            Split ab = CoupledCrushFront.split(a, b, budget, pa, pb);
            Split ba = CoupledCrushFront.split(b, a, budget, pb, pa);
            assertEquals(budget, ab.total());
            assertEquals(budget, ba.total());
            assertTrue(Math.abs(ab.toA() - ba.toB()) <= 1 + a.size() + b.size());
            assertTrue(Math.abs(ab.toB() - ba.toA()) <= 1 + a.size() + b.size());
            assertTrue(ab.toA() <= a.stream().mapToLong(Layer::workJoules).sum());
            assertTrue(ab.toB() <= b.stream().mapToLong(Layer::workJoules).sum());
        }
    }

    private static List<Layer> randomStack(Random random) {
        int depth = random.nextInt(6);
        List<Layer> out = new ArrayList<>();
        for (int i = 0; i < depth; i++) {
            long yield = random.nextBoolean() ? PLATE : random.nextBoolean() ? ARMOR : random.nextInt(1_000_000_000);
            out.add(new Layer(yield, random.nextInt(20_000)));
        }
        return out;
    }
}

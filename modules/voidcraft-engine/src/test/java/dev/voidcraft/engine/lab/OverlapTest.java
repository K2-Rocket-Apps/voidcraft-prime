package dev.voidcraft.engine.lab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** The overlap test itself, against cases worked out by hand and against points thrown at random. */
class OverlapTest {

    private static final LabHull CUBE = LabHull.box("cube", HandMadeRun.PLATE, 1, 1, 1);

    private static BodyMotion centred(Rotation turn, double x, double y, double z) {
        WorldVector out = turn.rotate(new ModelVector(0.5, 0.5, 0.5));
        return BodyMotion.still(new WorldPoint(x, y, z).plus(out.scaled(-1)), turn);
    }

    private static double deepest(LabHull one, BodyMotion oneAt, LabHull other, BodyMotion otherAt) {
        JudgeBody a = new JudgeBody("a", false, HandMadeRun.TABLE, cells -> one.forEach(HandMadeRun.TABLE, cells),
                oneAt);
        JudgeBody b = new JudgeBody("b", false, HandMadeRun.TABLE, cells -> other.forEach(HandMadeRun.TABLE, cells),
                otherAt);
        return Overlap.bodies(a, oneAt, b, otherAt, 0, (x, y) -> false).deepest;
    }

    @Test
    void cubesByHand() {
        BodyMotion middle = centred(Rotation.IDENTITY, 0, 0, 0);
        assertEquals(0.1, deepest(CUBE, middle, CUBE, centred(Rotation.IDENTITY, 0.9, 0.3, -0.2)), 1e-12);
        // An edge that points at a face reaches 0.7071 from the middle of its cube.
        double edge = Math.sqrt(0.5);
        assertEquals(0.1, deepest(CUBE, middle, CUBE, centred(Turn.about(0, 1, 0, 45), 0, 0, 0.5 + edge - 0.1)), 1e-12);
        assertTrue(deepest(CUBE, middle, CUBE, centred(Turn.about(0, 1, 0, 45), 0, 0, 0.5 + edge + 0.01)) < 0);
        // Two crossed edges: one runs along y, the other along x.
        BodyMotion along = centred(Turn.about(0, 1, 0, 45), 0, 0, 0);
        assertEquals(0.05, deepest(CUBE, along, CUBE, centred(Turn.about(1, 0, 0, 45), 0, 0, 2 * edge - 0.05)), 1e-12);
    }

    @Test
    void randomBoxesAgreeWithPointsThrownIntoThem() {
        Random random = new Random(7);
        int inside = 0;
        for (int round = 0; round < 300; round++) {
            LabHull one = LabHull.box("one", HandMadeRun.PLATE, 1 + random.nextInt(3), 1 + random.nextInt(3), 2);
            LabHull other = LabHull.box("other", HandMadeRun.PLATE, 2, 1 + random.nextInt(3), 1 + random.nextInt(3));
            BodyMotion a = centred(Turn.any(random), 0, 0, 0);
            BodyMotion b = centred(Turn.any(random), 3 * random.nextDouble(), 3 * random.nextDouble(),
                    3 * random.nextDouble());
            double depth = deepest(one, a, other, b);
            boolean hit = false;
            for (int point = 0; point < 3000 && !hit; point++) {
                WorldPoint at = a.toRegion(new ModelPoint(size(one, 0) * random.nextDouble(),
                        size(one, 1) * random.nextDouble(), size(one, 2) * random.nextDouble()));
                ModelPoint in = b.toBody(at);
                hit = in.x() > 0 && in.y() > 0 && in.z() > 0 && in.x() < size(other, 0) && in.y() < size(other, 1)
                        && in.z() < size(other, 2);
            }
            assertTrue(!hit || depth > 0, "round " + round + ": a point is in both, and the depth is " + depth);
            assertTrue(hit || depth < 0.3, "round " + round + ": no point is in both, and the depth is " + depth);
            inside += hit ? 1 : 0;
        }
        assertTrue(inside > 50 && inside < 250, "the rounds are too much alike: " + inside);
    }

    private static int size(LabHull box, int axis) {
        BlockCell last = box.cell(box.count() - 1);
        return 1 + (axis == 0 ? last.x() : axis == 1 ? last.y() : last.z());
    }
}

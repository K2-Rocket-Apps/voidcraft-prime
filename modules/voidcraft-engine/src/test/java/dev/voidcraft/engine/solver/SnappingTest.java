package dev.voidcraft.engine.solver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.CarriedLoad;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.body.Overload;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.engine.rule.ContactAnswer;
import dev.voidcraft.engine.rule.PairRule;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** What the planes across a hull have to pass on is the same from the sums as from every block by itself. */
class SnappingTest {

    private static final MaterialTable TABLE = LabTables.named(LabTables.TODAY);
    private static final BlockTypeId PLATE = LabTables.block("voidcraft:hull_plating");
    private static final BlockTypeId ARMOR = LabTables.block("voidcraft:capital_armor");
    private static final BlockTypeId GLASS = LabTables.block("minecraft:glass");

    private static EngineBody body(LabHull hull, List<CarriedLoad> loads) {
        return new EngineBody(new BodyStart(new BodyId(1), BodyKind.HULL, hull.with(TABLE),
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY), loads, List.of()), TABLE);
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[] {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    /** The push of the higher layers on the lower ones and its twist about cell (0, 0, 0), block by block. */
    private static double[] passed(EngineBody body, double[] place, double[] push, int axis, int plane) {
        double[] sum = new double[6];
        double[] arm = {place[0] - body.mass().centre().x(), place[1] - body.mass().centre().y(),
            place[2] - body.mass().centre().z()};
        double[] spin = times(Vec.inverse(Vec.numbers(body.mass().inertia())), cross(arm, push));
        body.forEachCell((x, y, z, material) -> {
            if ((axis == 0 ? x : axis == 1 ? y : z) < plane) {
                double kilograms = TABLE.row(material).kilograms();
                double[] at = {x + 0.5, y + 0.5, z + 0.5};
                double[] from = {at[0] - body.mass().centre().x(), at[1] - body.mass().centre().y(),
                    at[2] - body.mass().centre().z()};
                double[] turned = cross(spin, from);
                double[] gets = new double[3];
                for (int q = 0; q < 3; q++) {
                    gets[q] = kilograms * (push[q] / body.mass().kilograms() + turned[q]);
                }
                double[] twist = cross(at, gets);
                for (int q = 0; q < 3; q++) {
                    sum[q] += gets[q];
                    sum[3 + q] += twist[q] + kilograms / 6.0 * spin[q];
                }
            }
        });
        if (Math.floor(place[axis]) < plane) {
            double[] twist = cross(place, push);
            for (int q = 0; q < 3; q++) {
                sum[q] -= push[q];
                sum[3 + q] -= twist[q];
            }
        }
        return sum;
    }

    private static double[] times(double[] m, double[] v) {
        return new double[] {m[0] * v[0] + m[1] * v[1] + m[2] * v[2], m[3] * v[0] + m[4] * v[1] + m[5] * v[2],
            m[6] * v[0] + m[7] * v[1] + m[8] * v[2]};
    }

    /**
     * A row of ten plates along z, pushed aside at its low end with 10 kNs. The whole of it gets 1 m/s and turns with
     * 10,000 x 4.5 / 84,167 (10 t in a row of ten: 82,500 + 1,667 kg m²) rad/s about its middle. The five plates at
     * the end get 5,000 (1 + 2.5 x 0.5347) = 11,683 Ns, so the others give them 1,683 Ns.
     */
    @Test
    void aRowPushedAtItsEnd() {
        EngineBody row = body(LabHull.box("row", PLATE, 1, 1, 10), List.of());
        List<Overload> over = new Snapping(row, 1.0).pass(List.of(new double[] {0.5, 0.5, 0.5, 10_000, 0, 0}), 0.0,
                1e12);
        Overload middle = over.stream().filter(one -> one.axis() == 2 && one.plane() == 5).findFirst().orElseThrow();
        assertEquals(1_683, middle.push().x(), 1.0);
        assertEquals(0.0, middle.push().y(), 1e-9);
        // Planes 3 to 7 leave a quarter of ten plates on both sides.
        assertEquals(List.of(3, 4, 5, 6, 7),
                over.stream().filter(one -> one.axis() == 2).map(Overload::plane).toList());
    }

    @Test
    void aLoadOnTheHighFaceBelongsToTheBlockThatWasHit() {
        EngineBody row = body(LabHull.box("row", PLATE, 1, 1, 10), List.of());
        // A load going through the centre must be shared equally. The last three entries
        // name the block whose high face it reached, even if the point rounds onto the next.
        double[] exact = {0.5, 0.5, 5, 10_000, 0, 0, 0, 0, 4};
        double[] below = exact.clone();
        below[2] = Math.nextDown(5.0);
        Overload one = at(new Snapping(row, 1.0).pass(List.of(exact), 0, 1e12), 5);
        Overload other = at(new Snapping(row, 1.0).pass(List.of(below), 0, 1e12), 5);
        assertEquals(5_000, Math.abs(one.push().x()), 1e-6);
        assertEquals(other.push().x(), one.push().x(), 1e-6);
    }

    @Test
    void aDetachedEndCannotPayToSnapTheRest() {
        // The last hit had 6 MJ before the loose ten plates left. Only 4 MJ now
        // belongs to the twenty plates that still have a 5 MJ joint between them.
        EngineBody row = body(LabHull.box("beam", PLATE, 1, 1, 31), List.of());
        BlockCell gap = new BlockCell(0, 0, 20);
        row.remove(gap);
        row.motion(new BodyMotion(WorldPoint.ORIGIN, Rotation.IDENTITY, new WorldVector(20, 0, 0),
                WorldVector.ZERO));
        row.overloads(List.of(new Overload(2, 10, new ModelVector(1e6, 0, 0), ModelVector.ZERO)));
        EngineBody post = new EngineBody(new BodyStart(new BodyId(2), BodyKind.FIXED,
                LabHull.box("post", ARMOR, 1, 1, 1).with(TABLE),
                BodyMotion.still(new WorldPoint(-2, 0, 0), Rotation.IDENTITY), List.of(), List.of()), TABLE);
        Mover one = new Mover(row, 0, Outside.NONE, false);
        Mover two = new Mover(post, 1, Outside.NONE, false);
        one.lost.put(gap, two);
        ContactBook book = new ContactBook();
        LiveContact hit = new LiveContact(book.next(one, two),
                new ContactAnswer(new PairRule(BreakRule.BREAKS, BreakRule.HOLDS, false), 1, 0));
        hit.hit = 6e6;
        book.keep(hit);
        BreakRules rules = new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of());
        RegionSolver.Input input = new RegionSolver.Input(2, List.of(row, post), Map.of(), Set.of(), Map.of(),
                Map.of(), Set.of(), Set.of(), 2, rules, false, List.of(), List.of());
        GroupStep group = new GroupStep(input, 1, false, RegionConfig.STANDARD.withSnapWork(5e6 / 1.6e6),
                new Giving(new Materials(TABLE), rules), book, new Marks(), List.of(one, two), null);
        assertTrue(group.run());
        assertEquals(20, row.cellCount());
        assertEquals(4e6, row.energy(), 0.01);
    }

    /** In no time a plane passes on nothing, so all of a blow adds up, whatever the hull looks like. */
    @Test
    void lumpsOfAnyShape() {
        for (long seed = 1; seed <= 30; seed++) {
            Random random = new Random(seed);
            LabHull.Builder hull = LabHull.builder("lump");
            BlockTypeId[] kinds = {PLATE, ARMOR, GLASS};
            for (int cell = 0; cell < 700; cell++) {
                hull.put(random.nextInt(8) - 3, random.nextInt(7) + 40, random.nextInt(11) - 30,
                        kinds[random.nextInt(3)]);
            }
            EngineBody body = body(hull.build(), List.of());
            double[] place = {random.nextInt(8) - 2.5, random.nextInt(7) + 40.25, random.nextInt(11) - 29.5};
            double[] push = {1e5 * random.nextGaussian(), 1e5 * random.nextGaussian(), 1e5 * random.nextGaussian()};
            List<Overload> all = new Snapping(body, 1.0).pass(List.of(new double[] {place[0], place[1], place[2],
                push[0], push[1], push[2]}), 0.0, 1e15);
            for (Overload over : all) {
                String where = "seed " + seed + ", axis " + over.axis() + ", plane " + over.plane();
                double[] said = passed(body, place, push, over.axis(), over.plane());
                double[] is = {over.push().x(), over.push().y(), over.push().z()};
                for (int q = 0; q < 3; q++) {
                    // Pressing the two sides together does not count.
                    assertEquals(q == over.axis() ? Math.max(0.0, said[q]) : said[q], is[q], 1e-3, where);
                }
                double[] about = {0, 0, 0};
                about[over.axis()] = over.plane();
                double[] middle = middle(body, over.axis(), over.plane());
                double[] lever = cross(middle, new double[] {said[0], said[1], said[2]});
                assertEquals(said[3] - lever[0], over.twist().x(), 1e-2, where);
                assertEquals(said[4] - lever[1], over.twist().y(), 1e-2, where);
                assertEquals(said[5] - lever[2], over.twist().z(), 1e-2, where);
            }
        }
    }

    /** The middle of what the joints of a plane hold against pull. */
    private static double[] middle(EngineBody body, int axis, int plane) {
        double[] sum = new double[4];
        body.forEachCell((x, y, z, material) -> {
            int other = body.materialAt(x - (axis == 0 ? 1 : 0), y - (axis == 1 ? 1 : 0), z - (axis == 2 ? 1 : 0));
            if ((axis == 0 ? x : axis == 1 ? y : z) == plane && other != 0) {
                double holds = Math.min(Math.round(TABLE.row(material).staticStrength() / 256.0),
                        Math.round(TABLE.row(other).staticStrength() / 256.0));
                sum[0] += holds * (x + 0.5);
                sum[1] += holds * (y + 0.5);
                sum[2] += holds * (z + 0.5);
                sum[3] += holds;
            }
        });
        double[] middle = {sum[0] / sum[3], sum[1] / sum[3], sum[2] / sum[3]};
        middle[axis] = plane;
        return middle;
    }

    /** A load of the weight and shape of blocks does what those blocks would do. */
    @Test
    void aLoadCountsLikeBlocks() {
        LabHull.Builder heavy = LabHull.builder("heavy");
        heavy.put(0, 1, 0, PLATE);
        LabHull.Builder light = LabHull.builder("light");
        List<double[]> pushes = new ArrayList<>();
        for (int z = 0; z < 12; z++) {
            heavy.put(0, 0, z, PLATE);
            light.put(0, 0, z, PLATE);
        }
        pushes.add(new double[] {0.5, 0.5, 7.5, 20_000, 5_000, 0});
        double own = 1_000.0 / 6.0;
        CarriedLoad cargo = new CarriedLoad("crate", 1_000.0, new ModelPoint(0.5, 1.5, 0.5),
                InertiaTensor.rowMajor(own, 0, 0, 0, own, 0, 0, 0, own));
        List<Overload> blocks = new Snapping(body(heavy.build(), List.of()), 1.0).pass(pushes, 0.0, 1e12);
        List<Overload> load = new Snapping(body(light.build(), List.of(cargo)), 1.0).pass(pushes, 0.0, 1e12);
        assertEquals(at(blocks, 6).push().x(), at(load, 6).push().x(), 1e-6);
        assertEquals(at(blocks, 6).push().y(), at(load, 6).push().y(), 1e-6);
        same(at(blocks, 6).twist(), at(load, 6).twist());
    }

    private static Overload at(List<Overload> all, int plane) {
        return all.stream().filter(over -> over.axis() == 2 && over.plane() == plane).findFirst().orElseThrow();
    }

    private static void same(ModelVector one, ModelVector other) {
        assertEquals(0.0, one.plus(other.scaled(-1.0)).length(), 1e-6);
    }

    /** What added up goes down again while a plane passes on less than it holds, and is forgotten when nobody pays. */
    @Test
    void itGoesDownAgain() {
        EngineBody row = body(LabHull.box("row", PLATE, 1, 1, 10), List.of());
        // One joint of plates holds 180 kN sideways, so in a tenth of a second it passes on 18 kNs of the 50.
        row.overloads(List.of(new Overload(2, 5, new ModelVector(50_000, 0, 0), ModelVector.ZERO)));
        Snapping snapping = new Snapping(row, 1.0);
        List<Overload> after = snapping.pass(List.of(), 0.1, 1e12);
        assertEquals(1, after.size());
        assertEquals(32_000, after.get(0).push().x(), 1e-6);
        assertEquals(List.of(), snapping.pass(List.of(), 0.3, 1e12));
        assertEquals(List.of(), snapping.pass(List.of(), 0.1, 1.5e6));
        assertEquals(1, snapping.pass(List.of(), 0.1, 1.7e6).size());
        assertEquals(List.of(), new Snapping(row, 1.1).pass(List.of(), 0.1, 1.7e6));
    }
}

package dev.voidcraft.engine.contact;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.engine.lab.Approach;
import dev.voidcraft.engine.lab.CrashLab;
import dev.voidcraft.engine.lab.CrashReport;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.model.block.BlockTypeId;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Small boxes that hit each other any way they like: square, on an edge, on a corner, or just along a side. The judge
 * asks of each the same as of two ships: no pass-through, no bounce, no overlap, all damage paid for, the sums right,
 * and the same story whichever of the two is named first.
 */
class AnyWayTest {

    private static final List<BlockTypeId> BLOCKS = List.of(Small.PLATE, LabTables.block("minecraft:stone"),
            Small.ARMOR, LabTables.block("minecraft:dirt"));

    @Test
    void smallBoxesAt60() {
        judge(60.0, 40);
    }

    @Test
    void smallBoxesAt25() {
        judge(25.0, 40);
    }

    /** 1,250 kg at 60 m/s is 2.25 MJ, and the dirt takes 0.15 MJ of it before it is all gone. */
    @Test
    void aBodyCanLoseItsLastBlock() {
        CrashReport report = assertDoesNotThrow(() -> CrashLab.runBothWays(Approach.noseToNose(LabHull.box("clod",
                LabTables.block("minecraft:dirt"), 1, 1, 1), LabHull.box("wall", Small.ARMOR, 5, 5, 2), 60.0,
                Small.TABLE))).report();
        assertEquals("[]", report.faults().toString(), report::text);
        assertEquals(1, report.lost().get("clod"), report::text);
        assertEquals(0, report.lost().get("wall"), report::text);
    }

    private static void judge(double speed, int crashes) {
        List<String> refused = new ArrayList<>();
        for (int seed = 1; seed <= crashes; seed++) {
            Random random = new Random(seed);
            CrashReport report = CrashLab.runBothWays(Approach.seeded(box("first", random), box("second", random),
                    speed, seed, Small.TABLE)).report();
            if (!report.faults().isEmpty()) {
                refused.add(report.text());
            }
        }
        assertEquals(0, refused.size(), () -> refused.size() + " of " + crashes + " refused\n"
                + String.join("\n", refused));
    }

    private static LabHull box(String name, Random random) {
        return LabHull.box(name, BLOCKS.get(random.nextInt(BLOCKS.size())), 1 + random.nextInt(4),
                1 + random.nextInt(4), 1 + random.nextInt(6));
    }
}

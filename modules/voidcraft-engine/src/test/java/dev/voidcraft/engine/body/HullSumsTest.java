package dev.voidcraft.engine.body;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** What the planes across a hull weigh and hold is the same whether it was kept or is added up anew. */
class HullSumsTest {

    private static final MaterialTable TABLE = LabTables.named(LabTables.TODAY);
    private static final BlockTypeId PLATE = LabTables.block("voidcraft:hull_plating");
    private static final BlockTypeId ARMOR = LabTables.block("voidcraft:capital_armor");
    private static final BlockTypeId GLASS = LabTables.block("minecraft:glass");

    private static EngineBody body(LabHull hull) {
        return new EngineBody(new BodyStart(new BodyId(1), BodyKind.HULL, hull.with(TABLE),
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY), List.of(), List.of()), TABLE);
    }

    /** A body with the same blocks that never lost any. */
    private static HullSums anew(EngineBody body) {
        return new EngineBody(body.start(), TABLE).hull();
    }

    /** Two plates and a block of armour in a row along x, at y = 5 and z = -3. */
    @Test
    void threeBlocksByHand() {
        HullSums sums = body(LabHull.builder("row").put(0, 5, -3, PLATE).put(1, 5, -3, PLATE)
                .put(2, 5, -3, ARMOR).build()).hull();
        assertEquals(16_000, sums.layer(0, 1, 0));
        assertEquals(16_000 * 3, sums.layer(0, 1, 1));
        assertEquals(16_000 * 11 * -5, sums.layer(0, 1, 8));
        assertEquals(3 * 16_000, sums.layer(1, 5, 0));
        assertEquals(16_000 * (1 + 9 + 25), sums.layer(1, 5, 4));
        for (int plane = 1; plane <= 2; plane++) {
            // The plate is the weaker one of both joints. 750,000 N are 2,930 times 256 N.
            assertEquals(2_930, sums.plane(0, plane, HullSums.PULL));
            assertEquals(2_930 * 11, sums.plane(0, plane, HullSums.PULL_U));
            assertEquals(2_930 * 25, sums.plane(0, plane, HullSums.PULL_VV));
            assertEquals(180_000, sums.plane(0, plane, HullSums.SHEAR));
            assertEquals(1_600_000, sums.plane(0, plane, HullSums.TEAR));
            assertEquals(1, sums.plane(0, plane, HullSums.JOINTS));
        }
        assertEquals(0, sums.plane(0, 0, HullSums.JOINTS));
        assertEquals(0, sums.plane(0, 3, HullSums.JOINTS));
        assertEquals(0, sums.plane(1, 5, HullSums.JOINTS));
    }

    @Test
    void keptSumsAreTheSameAsNewOnes() {
        for (long seed = 1; seed <= 20; seed++) {
            Random random = new Random(seed);
            LabHull.Builder hull = LabHull.builder("lump");
            BlockTypeId[] kinds = {PLATE, ARMOR, GLASS};
            for (int cell = 0; cell < 600; cell++) {
                hull.put(random.nextInt(12) - 3, random.nextInt(9) + 40, random.nextInt(20) - 30,
                        kinds[random.nextInt(3)]);
            }
            EngineBody body = body(hull.build());
            body.hull();
            for (int deed = 0; deed < 300; deed++) {
                BlockCell cell = new BlockCell(random.nextInt(14) - 4, random.nextInt(11) + 39,
                        random.nextInt(22) - 31);
                if (random.nextInt(4) == 0) {
                    body.place(cell, TABLE.number(kinds[random.nextInt(3)], Place.HULL));
                } else {
                    body.remove(cell);
                }
                if (deed % 50 == 0) {
                    assertEquals(anew(body), body.hull(), "seed " + seed + ", deed " + deed);
                }
            }
            assertEquals(anew(body), body.hull(), "seed " + seed);
        }
    }

    /** A step is worked out on a fork, and may be thrown away. */
    @Test
    void aForkKeepsItsOwn() {
        EngineBody body = body(LabHull.box("box", PLATE, 6, 5, 9));
        HullSums before = body.hull();
        EngineBody fork = body.fork();
        for (int x = 0; x < 6; x++) {
            fork.remove(new BlockCell(x, 0, 0));
        }
        assertEquals(anew(body), body.hull());
        assertEquals(before, body.hull());
        assertEquals(anew(fork), fork.hull());
        body.remove(new BlockCell(3, 3, 8));
        assertEquals(anew(body), body.hull());
        assertEquals(anew(fork), fork.hull());
    }

    @Test
    void aPieceTakesItsPartAlong() {
        for (int layers : new int[] {1, 4, 7}) {
            EngineBody body = body(LabHull.box("box", PLATE, 3, 4, 9));
            body.hull();
            List<BlockCell> cells = new ArrayList<>();
            body.forEachCell((x, y, z, material) -> {
                if (z < layers) {
                    cells.add(new BlockCell(x, y, z));
                }
            });
            EngineBody piece = body.split(cells, Set.of());
            assertEquals(anew(body), body.hull());
            assertEquals(anew(piece), piece.hull());
        }
    }
}

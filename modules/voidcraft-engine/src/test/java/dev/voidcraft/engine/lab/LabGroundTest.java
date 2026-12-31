package dev.voidcraft.engine.lab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.ground.GroundState;
import dev.voidcraft.engine.ground.GroundWater;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import java.util.Optional;
import java.util.function.IntPredicate;
import org.junit.jupiter.api.Test;

/** The ground of the lab says what its name says. */
class LabGroundTest {

    private static final MaterialTable TABLE = LabTables.named(LabTables.TODAY);
    private static final int SOIL = TABLE.number(LabTables.block("minecraft:dirt"), Place.GROUND);
    private static final int ROCK = TABLE.number(LabTables.block("minecraft:stone"), Place.GROUND);

    private static void rows(LabGround ground, IntPredicate soil, int deep) {
        assertEquals(GroundState.EMPTY, ground.state(5, 0, 7));
        for (int y = -1; y >= -deep; y--) {
            assertEquals(GroundState.BREAKABLE, ground.state(5, y, 7));
            assertEquals(soil.test(y) ? SOIL : ROCK, ground.material(5, y, 7), ground + " at " + y);
        }
    }

    @Test
    void layersComeInTheirOrder() {
        rows(LabGround.rock(TABLE), y -> false, 80);
        rows(LabGround.soil(TABLE), y -> y >= -64, 80);
        rows(LabGround.mixed(TABLE), y -> y >= -3 || y < -5 && y >= -9, 80);
        assertEquals(GroundState.RIGID, LabGround.soil(TABLE).rigid().state(0, -1, 0));
        assertEquals(SOIL, LabGround.soil(TABLE).rigid().material(0, -1, 0));
        assertEquals(GroundState.EMPTY, LabGround.cave(TABLE, 2).state(0, -3, 0));
    }

    /** What a section says of its water at once is what its cells say one by one. */
    @Test
    void aSectionSaysWhatItsCellsSay() {
        for (LabGround ground : new LabGround[] {LabGround.rock(TABLE), LabGround.rock(TABLE).under(20.5),
            LabGround.rock(TABLE).under(-3), LabGround.mountain(TABLE).under(40), LabGround.rock(TABLE).under(48)}) {
            for (int sectionY = -2; sectionY < 5; sectionY++) {
                for (int sectionZ = -1; sectionZ < 3; sectionZ++) {
                    int full = 0;
                    int wet = 0;
                    for (int y = sectionY << 4; y < (sectionY << 4) + 16; y++) {
                        for (int z = sectionZ << 4; z < (sectionZ << 4) + 16; z++) {
                            double height = ground.fluidHeight(3, y, z);
                            assertEquals(height > 0.0, ground.fluid(3, y, z).isPresent());
                            full += height == 1.0 ? 1 : 0;
                            wet += height > 0.0 ? 1 : 0;
                        }
                    }
                    GroundWater says = ground.water(0, sectionY, sectionZ);
                    String where = ground + ", section " + sectionY + " " + sectionZ;
                    assertTrue(says != GroundWater.ALL || full == 256, where);
                    assertTrue(says != GroundWater.NONE || wet == 0, where);
                }
            }
        }
        assertEquals(Optional.of(LabTables.block("minecraft:water")), LabGround.rock(TABLE).under(4).fluid(0, 1, 0));
        assertEquals(0.5, LabGround.rock(TABLE).under(4.5).fluidHeight(0, 4, 0));
    }

    @Test
    void aRidgeIsThreeBlocksWide() {
        LabGround ridge = LabGround.ridge(TABLE, true, 4);
        for (int z = 0; z < 9; z++) {
            boolean on = z >= 3 && z <= 5;
            assertEquals(on ? GroundState.BREAKABLE : GroundState.EMPTY, ridge.state(100, -1, z), "at " + z);
            assertEquals(GroundState.EMPTY, ridge.state(100, 0, z), "at " + z);
            assertEquals(GroundState.BREAKABLE, ridge.state(100, -201, z), "at " + z);
        }
        assertEquals(GroundState.BREAKABLE, LabGround.ridge(TABLE, false, 4).state(4, -1, 100));
        assertEquals(GroundState.EMPTY, LabGround.ridge(TABLE, false, 4).state(100, -1, 4));
    }
}

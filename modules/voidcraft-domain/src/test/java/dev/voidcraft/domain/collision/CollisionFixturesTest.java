package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.model.space.BlockCell;
import org.junit.jupiter.api.Test;

class CollisionFixturesTest {
    @Test
    void thinWallCannotQuietlyBecomeAThickWall() {
        var cells = CollisionFixtures.terrain("thin");
        assertEquals(33 * 17, cells.size());
        assertTrue(cells.stream().allMatch(c -> c.cell().z() == 0));
        assertEquals("minecraft:stone", cells.get(0).block());
    }

    @Test
    void rampRisesExactlyOneBlockPerMetre() {
        var cells = CollisionFixtures.terrain("ramp");
        assertTrue(cells.stream().anyMatch(c -> c.cell().equals(new BlockCell(0, 8, 8))));
        assertFalse(cells.stream().anyMatch(c -> c.cell().equals(new BlockCell(0, 9, 8))));
    }

    @Test
    void groundPadsAreThreeFullCellsDeepSoAFastDropQualifies() {
        for (String kind : new String[] {"stone", "bedrock", "dirt"}) {
            var cells = CollisionFixtures.terrain(kind);
            for (int y = -2; y <= 0; y++) {
                int depth = y;
                assertTrue(cells.stream().anyMatch(c -> c.cell().equals(new BlockCell(0, depth, 0))), kind + " " + y);
            }
            assertFalse(cells.stream().anyMatch(c -> c.cell().equals(new BlockCell(0, -3, 0))), kind);
        }
    }

    @Test
    void allFixturesAreBoundedAndCellsAreUnique() {
        for (String kind : new String[] {"stone", "bedrock", "step", "ramp", "wall", "overhang", "thin", "water"}) {
            var cells = CollisionFixtures.terrain(kind);
            assertFalse(cells.isEmpty(), kind);
            assertTrue(cells.size() <= 10000, kind);
            assertEquals(cells.size(), cells.stream().map(CollisionFixtures.Cell::cell).distinct().count(), kind);
        }
        assertThrows(IllegalArgumentException.class, () -> CollisionFixtures.terrain("village"));
        assertEquals("voidcraft:structural_rib", CollisionFixtures.material("structural_rib"));
        assertThrows(IllegalArgumentException.class, () -> CollisionFixtures.material("tnt"));
    }
}

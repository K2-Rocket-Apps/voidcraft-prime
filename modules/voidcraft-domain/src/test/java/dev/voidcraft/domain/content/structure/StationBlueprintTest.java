package dev.voidcraft.domain.content.structure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.content.SpaceMaterial;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StationBlueprintTest {

    private static final long GOLDEN_SEED = 12_345L;

    @Test
    @DisplayName("the same seed and radius give the same station cell for cell, and another seed another station")
    void deterministic() {
        StationBlueprint a = new StationBlueprint(GOLDEN_SEED, 28);
        StationBlueprint b = new StationBlueprint(GOLDEN_SEED, 28);
        long differing = 0;
        long solid = 0;
        BlockBox box = a.bounds();
        StationBlueprint other = new StationBlueprint(GOLDEN_SEED + 1, 28);
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int y = box.minY(); y <= box.maxY(); y++) {
                for (int z = box.minZ(); z <= box.maxZ(); z++) {
                    Optional<SpaceMaterial> cell = a.materialAt(x, y, z);
                    assertEquals(cell, b.materialAt(x, y, z), x + "," + y + "," + z);
                    solid += cell.isPresent() ? 1 : 0;
                    differing += cell.equals(other.materialAt(x, y, z)) ? 0 : 1;
                }
            }
        }
        assertTrue(solid > 1_500, "got " + solid);
        assertTrue(differing > 0, "another seed built the same station");
    }

    @Test
    @DisplayName("nothing is farther than the radius, from the smallest station to the largest")
    void boundedByTheRadius() {
        for (long radius : new long[] {16, 28, 44, 128}) {
            StationBlueprint station = new StationBlueprint(7L, radius);
            BlockBox box = station.bounds();
            assertTrue(box.minX() >= -radius && box.maxX() <= radius && box.minY() >= -radius
                    && box.maxY() <= radius && box.minZ() >= -radius && box.maxZ() <= radius, "radius " + radius);
            assertTrue(Cells.allWithin(station, radius), "radius " + radius);
        }
    }

    @Test
    @DisplayName("a station is built of hull, ribs, windows, lights and a walkway, and carries no salvage")
    void palette() {
        Map<SpaceMaterial, Long> census = Cells.census(new StationBlueprint(GOLDEN_SEED, 40));
        for (SpaceMaterial material : new SpaceMaterial[] {SpaceMaterial.HULL_PLATE, SpaceMaterial.HULL_RIB,
            SpaceMaterial.HULL_WINDOW, SpaceMaterial.HULL_LIGHT, SpaceMaterial.WALKWAY}) {
            assertTrue(census.getOrDefault(material, 0L) > 0, material + " never appears");
        }
        assertFalse(census.containsKey(SpaceMaterial.LOOT_CHEST));
        assertFalse(census.containsKey(SpaceMaterial.SLAG));
        assertFalse(census.containsKey(SpaceMaterial.ROCK_DEEP));
    }

    @Test
    @DisplayName("a station is sealed: the air in its hub, spokes, ring and mast never reaches the outside")
    void sealed() {
        for (long radius : new long[] {16, 28, 44}) {
            // The ring alone holds 2 pi rc cross-sections of at least 18 open cells, so a fill that reaches
            // fewer than that never got out of the hub, and "sealed" would be an empty claim.
            long ringInterior = (long) (2 * Math.PI * Math.floor(0.78 * radius) * 18);
            for (long seed : new long[] {1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, GOLDEN_SEED}) {
                Cells.Flood flood = Cells.floodFromOrigin(new StationBlueprint(seed, radius));
                assertFalse(flood.escaped(), "seed " + seed + " radius " + radius + " leaks");
                assertTrue(flood.visited() >= ringInterior,
                        "seed " + seed + " radius " + radius + " only fills " + flood.visited() + " cells");
            }
        }
    }

    @Test
    @DisplayName("the ring's tube is hollow: most cross-sections have a closed 7 by 7 wall around open air")
    void ringIsATube() {
        StationBlueprint station = new StationBlueprint(GOLDEN_SEED, 44);
        // Walk a circle of the ring's own radius and test the cross-section at each angle: the centreline is
        // at 0.78 of the radius, rounded down, and the tube reaches three cells either side of it.
        int rc = (int) Math.floor(0.78 * 44);
        int closed = 0;
        int sections = 360;
        for (int i = 0; i < sections; i++) {
            double angle = 2.0 * Math.PI * i / sections;
            boolean wall = true;
            boolean air = true;
            for (int ru = -3; ru <= 3; ru++) {
                for (int dy = -3; dy <= 3; dy++) {
                    int x = (int) Math.round((rc + ru) * Math.cos(angle));
                    int z = (int) Math.round((rc + ru) * Math.sin(angle));
                    boolean present = station.materialAt(x, dy, z).isPresent();
                    boolean outline = Math.max(Math.abs(ru), Math.abs(dy)) == 3;
                    boolean upperInterior = Math.abs(ru) <= 1 && dy >= -1 && dy <= 1;
                    if (outline && !present) {
                        wall = false;
                    }
                    if (upperInterior && present) {
                        air = false;
                    }
                }
            }
            if (wall && air) {
                closed++;
            }
        }
        assertTrue(closed >= sections * 6 / 10, "only " + closed + " of " + sections + " sections are closed tubes");
    }

    @Test
    @DisplayName("a station is smaller than its radius cubed would be: it is a frame, not a lump")
    void isAFrame() {
        StationBlueprint station = new StationBlueprint(GOLDEN_SEED, 40);
        long solid = Cells.total(Cells.census(station));
        assertTrue(solid < station.bounds().volume() / 20, solid + " of " + station.bounds().volume());
    }

    @Test
    @DisplayName("a radius below 16 m cannot be built and is refused")
    void tooSmall() {
        assertThrows(IllegalArgumentException.class, () -> new StationBlueprint(1L, 15));
    }

    @Test
    @DisplayName("G-pin: the station of seed 12345 and radius 28 has these exact block counts")
    void golden() {
        Map<SpaceMaterial, Long> census = Cells.census(new StationBlueprint(GOLDEN_SEED, 28));
        assertEquals(5_562L, Cells.total(census));
        assertEquals(3_396L, census.get(SpaceMaterial.HULL_PLATE));
        assertEquals(1_252L, census.get(SpaceMaterial.HULL_RIB));
        assertEquals(216L, census.get(SpaceMaterial.HULL_WINDOW));
        assertEquals(42L, census.get(SpaceMaterial.HULL_LIGHT));
        assertEquals(656L, census.get(SpaceMaterial.WALKWAY));
        assertNotEquals(census, Cells.census(new StationBlueprint(GOLDEN_SEED + 1, 28)));
    }
}

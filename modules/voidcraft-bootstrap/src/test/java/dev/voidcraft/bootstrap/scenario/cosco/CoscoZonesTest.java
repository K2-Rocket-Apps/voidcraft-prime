package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.SealCatalog;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Her pressure zones hold air: with the doors in every zone bulkhead and in her hull shut and the doors
 * inside each zone open, gas let loose in a zone reaches every room the plan puts in that zone and both
 * of its life-support units — its decks joined by their ventilation trunks — and nothing of any other
 * zone or of space. Which cells pass gas is decided by the production seal table, the one the
 * atmosphere mirror uses, applied to the blocks the generator emitted.
 */
class CoscoZonesTest {

    private static final SealCatalog SEALS = ProductionSealCatalog.create();

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void everyZoneIsSealedFromTheOthersAndFromSpaceWithItsDoorsShut(HullProfile profile) {
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoLayout layout = raster.hull.layout();
        long[] seen = new long[(raster.blocks.length >>> 6) + 1];
        long interiorAir = countInteriorAir(raster, layout);
        long flooded = 0;
        assertTrue(layout.zones().size() >= HullExpectations.of(profile).minZones(),
                "a capital hull is many zones: " + layout.zones().size());
        Set<Integer> ids = new HashSet<>();
        for (CoscoLayout.Zone zone : layout.zones()) {
            assertTrue(ids.add(zone.id()), "zone ids are unique: " + zone.id());
            assertEquals(zone.id(), layout.zoneOf(zone.seed().x(), zone.seed().y(), zone.seed().z()),
                    zone.name() + "'s seed lies in it");
            assertTrue(conducts(raster, layout, zone.seed().x(), zone.seed().y(), zone.seed().z()),
                    zone.name() + "'s seed is air");
            Flood flood = flood(raster, layout, zone.seed(), seen);
            List<String> leaks = new ArrayList<>();
            for (int index : flood.cells) {
                BlockCell cell = cellOf(raster, index);
                int other = layout.zoneOf(cell.x(), cell.y(), cell.z());
                if (other != zone.id() && leaks.size() < 5) {
                    leaks.add(cell + (other == 0 ? " (outside the hull)" : " (zone " + other + ")"));
                }
            }
            assertTrue(!flood.escaped && leaks.isEmpty(), zone.name() + " leaks: escaped=" + flood.escaped + " "
                    + leaks);
            assertTrue(zone.lifeSupport().size() >= 2, zone.name() + " has two life-support units");
            for (BlockCell unit : zone.lifeSupport()) {
                assertEquals(CoscoBlocks.Block.LIFE_SUPPORT, raster.at(unit), zone.name() + "'s unit at " + unit);
                boolean breathes = false;
                for (BlockCell beside : List.of(unit.offset(1, 0, 0), unit.offset(-1, 0, 0), unit.offset(0, 1, 0),
                        unit.offset(0, 0, 1), unit.offset(0, 0, -1))) {
                    breathes |= flood.contains(raster, beside);
                }
                assertTrue(breathes, zone.name() + "'s life support at " + unit + " stands in its air");
            }
            flooded += flood.cells.length;
        }
        for (CoscoLayout.Room room : layout.rooms()) {
            BlockCell a = room.anchor();
            assertEquals(room.zone(), layout.zoneOf(a.x(), a.y(), a.z()), room.name() + " is in the zone it names");
            int index = raster.index(a.x(), a.y(), a.z());
            assertTrue((seen[index >>> 6] & (1L << index)) != 0, room.name() + " at " + a
                    + " shares its zone's air");
        }
        // Air no zone's flood reaches is a pocket sealed off from every zone: the warp core's reserved
        // column inside its glass, and the wedges under the saucer's sloping skin at its rim that are too
        // low to be rooms. Allowed only as a trace.
        long pockets = interiorAir - flooded;
        assertTrue(pockets >= 0 && pockets < interiorAir / 50, "sealed-off air pockets: " + pockets + " of "
                + interiorAir + " interior air cells");
    }

    private static long countInteriorAir(CoscoRaster raster, CoscoLayout layout) {
        long count = 0;
        for (int x = raster.minX; x <= raster.maxX(); x++) {
            for (int y = raster.minY; y <= raster.maxY(); y++) {
                for (int z = raster.minZ; z <= raster.maxZ(); z++) {
                    // Every cell of the shell is a block, so air inside the hull is interior air.
                    if (conducts(raster, layout, x, y, z) && layout.zoneOf(x, y, z) != 0) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    /** Whether gas crosses a cell, as the atmosphere mirror would classify what is there. */
    static boolean conducts(CoscoRaster raster, CoscoLayout layout, int x, int y, int z) {
        CoscoBlocks.Block block = raster.at(x, y, z);
        if (block == null) {
            return true;
        }
        if (block.role() == CoscoBlocks.Role.DOOR) {
            // Inside a zone its doors stand open; in a zone's bulkhead or the hull they are shut.
            return !layout.onZoneBand(x, y, z) && !opensToSpace(layout, x, y, z) && !outerDoor(layout, x, y, z);
        }
        boolean fills = block.role() != CoscoBlocks.Role.COVERING && block.role() != CoscoBlocks.Role.PLANT;
        CellSubstance substance = SEALS.classify(new BlockSample(new BlockCell(x, y, z), block.id(), fills))
                .substance();
        return substance == CellSubstance.AIR || substance == CellSubstance.VENT
                || substance == CellSubstance.DOOR_OPEN || substance == CellSubstance.BREACH;
    }

    /** An airlock's outer door is a hull door whatever stands in front of it: a skin one block thick is cut for it. */
    private static boolean outerDoor(CoscoLayout layout, int x, int y, int z) {
        for (AirlockModule lock : layout.airlocks()) {
            if (lock.outerDoor().contains(new BlockCell(x, y, z))) {
                return true;
            }
        }
        return false;
    }

    private static boolean opensToSpace(CoscoLayout layout, int x, int y, int z) {
        return layout.zoneOf(x + 1, y, z) == 0 || layout.zoneOf(x - 1, y, z) == 0 || layout.zoneOf(x, y + 1, z) == 0
                || layout.zoneOf(x, y - 1, z) == 0 || layout.zoneOf(x, y, z + 1) == 0
                || layout.zoneOf(x, y, z - 1) == 0;
    }

    private record Flood(int[] cells, boolean escaped) {

        boolean contains(CoscoRaster raster, BlockCell cell) {
            int index = raster.index(cell.x(), cell.y(), cell.z());
            for (int c : cells) {
                if (c == index) {
                    return true;
                }
            }
            return false;
        }
    }

    private static Flood flood(CoscoRaster raster, CoscoLayout layout, BlockCell seed, long[] seen) {
        int[] queue = new int[1 << 16];
        int head = 0;
        int tail = 0;
        boolean escaped = false;
        int start = raster.index(seed.x(), seed.y(), seed.z());
        seen[start >>> 6] |= 1L << start;
        queue[tail++] = start;
        int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        while (head < tail) {
            BlockCell cell = cellOf(raster, queue[head++]);
            for (int[] s : steps) {
                int x = cell.x() + s[0];
                int y = cell.y() + s[1];
                int z = cell.z() + s[2];
                if (!raster.inGrid(x, y, z)) {
                    escaped = true;
                    continue;
                }
                int index = raster.index(x, y, z);
                if ((seen[index >>> 6] & (1L << index)) != 0 || !conducts(raster, layout, x, y, z)) {
                    continue;
                }
                seen[index >>> 6] |= 1L << index;
                if (tail == queue.length) {
                    queue = Arrays.copyOf(queue, queue.length * 2);
                }
                queue[tail++] = index;
            }
        }
        return new Flood(Arrays.copyOf(queue, tail), escaped);
    }

    private static BlockCell cellOf(CoscoRaster raster, int index) {
        int z = index % raster.sizeZ + raster.minZ;
        int rest = index / raster.sizeZ;
        int y = rest % raster.sizeY + raster.minY;
        int x = rest / raster.sizeY + raster.minX;
        return new BlockCell(x, y, z);
    }
}

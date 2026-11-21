package dev.voidcraft.bootstrap.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.Blueprint;
import dev.voidcraft.bootstrap.scenario.EndeavourHull;
import dev.voidcraft.bootstrap.scenario.EndeavourThreeHull;
import dev.voidcraft.bootstrap.scenario.EndeavourTwoHull;
import dev.voidcraft.bootstrap.scenario.StrakeHull;
import dev.voidcraft.domain.planet.PlanetTransferPorts.WorkBudget;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.space.BlockCell;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * ADR-0170 Amendment 1: the three Endeavours fit every bound a crossing holds them to, wherever the shipyard puts them
 * and however they are turned, and the next hull up (the Strake) is still refused {@code HULL_LIMIT}. Every number the
 * amendment states is decided here from the blueprints the spawns build, not typed in.
 */
class EndeavourPlanetLimitsTest {

    private static Map<String, Blueprint> endeavours() {
        Map<String, Blueprint> ships = new LinkedHashMap<>();
        ships.put("Endeavour", EndeavourHull.blueprint());
        ships.put(EndeavourTwoHull.SHIP_NAME, EndeavourTwoHull.blueprint());
        ships.put(EndeavourThreeHull.SHIP_NAME, EndeavourThreeHull.blueprint());
        return ships;
    }

    /** Min and max cell of a blueprint, as {minX, minY, minZ, maxX, maxY, maxZ}. */
    private static int[] box(Blueprint blueprint) {
        int[] b = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE,
            Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (BlockCell c : blueprint.blocks().keySet()) {
            b[0] = Math.min(b[0], c.x()); b[1] = Math.min(b[1], c.y()); b[2] = Math.min(b[2], c.z());
            b[3] = Math.max(b[3], c.x()); b[4] = Math.max(b[4], c.y()); b[5] = Math.max(b[5], c.z());
        }
        return b;
    }

    /** The occupied 16-by-16 columns the census counts when the blueprint's origin lands at (ox, oz) mod 16. */
    private static int columns(Blueprint blueprint, int ox, int oz) {
        Set<Long> columns = new HashSet<>();
        for (BlockCell c : blueprint.blocks().keySet()) {
            columns.add(((long) Math.floorDiv(c.x() + ox, 16) << 32)
                    ^ (Math.floorDiv(c.z() + oz, 16) & 0xffffffffL));
        }
        return columns.size();
    }

    @Test
    void everyEndeavourIsWithinTheHullLimitWhereverTheShipyardPutsHer() {
        for (Map.Entry<String, Blueprint> ship : endeavours().entrySet()) {
            int blocks = ship.getValue().blocks().size();
            assertTrue(blocks <= PlanetTransfer.MAX_HULL_BLOCKS, ship.getKey() + " has " + blocks + " blocks");
            assertEquals(2_374, blocks, ship.getKey() + ": the three share one layout");
            int worst = 0;
            for (int ox = 0; ox < 16; ox++) {
                for (int oz = 0; oz < 16; oz++) {
                    worst = Math.max(worst, columns(ship.getValue(), ox, oz));
                }
            }
            assertTrue(worst <= PlanetTransfer.MAX_COLUMNS, ship.getKey() + " straddles " + worst + " columns");
            assertEquals(12, worst, ship.getKey() + ": a 27 by 48 footprint straddles at most 3 by 4 columns");
        }
    }

    @Test
    void theStrakeIsStillRefused() {
        assertTrue(StrakeHull.blueprint().blocks().size() > PlanetTransfer.MAX_HULL_BLOCKS,
                "an escort is not an Endeavour-class hull: she stays HULL_LIMIT until the engine moves incrementally");
    }

    @Test
    void theCensusOfAnEndeavourBoxIsAFewTicksAndItsTicketsFitTheBudget() {
        for (Map.Entry<String, Blueprint> ship : endeavours().entrySet()) {
            int[] b = box(ship.getValue());
            long width = b[3] - b[0] + 1L, height = b[4] - b[1] + 1L, depth = b[5] - b[2] + 1L;
            long cells = width * height * depth;
            long ticks = (cells + WorkBudget.MAX_CELLS - 1) / WorkBudget.MAX_CELLS;
            assertTrue(ticks <= 16, ship.getKey() + ": " + cells + " cells take " + ticks + " ticks a census");
            // PlanetRuntime.censusChunks: the world chunks under her source box (inflated by two blocks, at any yaw)
            // plus her shipyard columns in both dimensions. Her shipyard box straddles at most this many columns:
            long yardColumns = ((width + 15) / 16 + 1) * ((depth + 15) / 16 + 1);
            double diagonal = Math.hypot(width, depth) + 4 + 2 * 6; // six blocks of crew envelope above and round
            long world = (long) Math.pow(Math.ceil(diagonal / 16) + 1, 2);
            long tickets = world + 2 * yardColumns;
            assertTrue(tickets <= WorkBudget.MAX_TICKETS, ship.getKey() + " would want " + tickets + " tickets");
        }
    }
}

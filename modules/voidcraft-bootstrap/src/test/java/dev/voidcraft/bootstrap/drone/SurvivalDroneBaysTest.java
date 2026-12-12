package dev.voidcraft.bootstrap.drone;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SurvivalDroneBaysTest {
    @Test
    void inspectionRequiresClearTravelASealedCrewDoorAndTheCapitalFloor() {
        var base = new BlockCell(-95, 64, 33);
        Map<BlockCell, BlockSample> cells = new HashMap<>();
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                put(cells, base.offset(x, 0, z), "capital_hull_plate");
                put(cells, base.offset(x, 4, z), "drone_bay_leaf");
            }
        }
        put(cells, base, "drone_bay_controller");
        put(cells, base.offset(1, 0, 0), "drone_bay_feed");
        for (int n = -1; n <= 1; n++) {
            for (int y = 1; y <= 3; y++) {
                put(cells, base.offset(-2, y, n), "bulkhead_plating");
                put(cells, base.offset(2, y, n), "bulkhead_plating");
                put(cells, base.offset(n, y, -2), "bulkhead_plating");
                put(cells, base.offset(n, y, 2), "bulkhead_plating");
            }
        }
        assertNotNull(SurvivalDroneBays.inspect(base, cells));
        put(cells, base.offset(-2, 1, 0), "pressure_door");
        put(cells, base.offset(-2, 2, 0), "pressure_door");
        assertNull(SurvivalDroneBays.inspect(base, cells));
        assertTrue(SurvivalDroneBays.capitalDeck(base, cells));
        put(cells, base.offset(-1, 0, 1), "hull_plating");
        assertFalse(SurvivalDroneBays.capitalDeck(base, cells));
        put(cells, base.offset(1, 6, 1), "hull_plating");
        assertNotNull(SurvivalDroneBays.inspect(base, cells));
    }

    private static void put(Map<BlockCell, BlockSample> cells, BlockCell at, String id) {
        cells.put(at, new BlockSample(at, new BlockTypeId("voidcraft", id), true));
    }
}

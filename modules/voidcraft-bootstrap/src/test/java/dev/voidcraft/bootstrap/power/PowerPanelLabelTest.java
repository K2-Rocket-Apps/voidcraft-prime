package dev.voidcraft.bootstrap.power;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentLookup;
import dev.voidcraft.model.space.BlockCell;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** A breaker's name comes from the ship's geometry, never from the order her room names arrived in. */
class PowerPanelLabelTest {

    private static final BlockCell BREAKER = new BlockCell(-3, 2, 0);
    private static final BlockCell PORT = new BlockCell(-4, 2, 1);
    private static final BlockCell STARBOARD = new BlockCell(4, 2, 1);

    /** Both cabins are one compartment (their door stands open); the breaker stands in it, near the port cabin. */
    private static final CompartmentLookup ONE_ROOM = cell -> Math.abs(cell.x()) <= 5 && cell.y() == 2
            ? Optional.of(new CompartmentId(7)) : Optional.empty();

    @Test
    void theNearestNameInTheRoomWinsWhicheverArrivedFirst() {
        Map<BlockCell, String> portFirst = new LinkedHashMap<>();
        portFirst.put(PORT, "Port cabin");
        portFirst.put(STARBOARD, "Starboard cabin");
        Map<BlockCell, String> starboardFirst = new LinkedHashMap<>();
        starboardFirst.put(STARBOARD, "Starboard cabin");
        starboardFirst.put(PORT, "Port cabin");
        assertEquals("Port cabin", PowerPanelProjector.labels(Optional.of(ONE_ROOM), portFirst).apply(BREAKER));
        assertEquals("Port cabin", PowerPanelProjector.labels(Optional.of(ONE_ROOM), starboardFirst).apply(BREAKER));
    }

    /** Two names equally near: the lower cell (x, then y, then z) wins, again whatever the order. */
    @Test
    void anEvenTieIsBrokenByCellOrder() {
        BlockCell middle = new BlockCell(0, 2, 0);
        Map<BlockCell, String> a = new LinkedHashMap<>();
        a.put(STARBOARD, "Starboard cabin");
        a.put(new BlockCell(-4, 2, 1), "Port cabin");
        Map<BlockCell, String> b = new LinkedHashMap<>();
        b.put(new BlockCell(-4, 2, 1), "Port cabin");
        b.put(STARBOARD, "Starboard cabin");
        assertEquals("Port cabin", PowerPanelProjector.labels(Optional.of(ONE_ROOM), a).apply(middle));
        assertEquals("Port cabin", PowerPanelProjector.labels(Optional.of(ONE_ROOM), b).apply(middle));
    }
}

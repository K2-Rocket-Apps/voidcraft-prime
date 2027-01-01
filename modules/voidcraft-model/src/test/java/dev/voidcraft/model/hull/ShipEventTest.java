package dev.voidcraft.model.hull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.hull.ShipEvent.Kind;
import dev.voidcraft.model.space.DimensionKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ShipEventTest {

    private static final ShipId HULL = new ShipId(1, 7);
    private static final ShipId PIECE = new ShipId(2, 3);
    private static final RegionId REGION = RegionId.local(new DimensionKey("voidcraft", "space"));

    @Test
    void theEventListAndTheRegionItDescribesArePublishedTogether() {
        var spawned = ShipEvent.of(1, HULL, Kind.SPAWNED);
        var slept = ShipEvent.of(2, HULL, Kind.RESTED);
        var woke = ShipEvent.of(2, HULL, Kind.WOKE);
        var gone = ShipEvent.of(3, HULL, Kind.REMOVED);
        var events = new ArrayList<>(List.of(spawned, slept, woke, gone));
        var view = new EngineView(REGION, 1, 3, 1, Map.of(), events);
        events.clear();
        assertEquals(List.of(spawned, slept, woke, gone), view.events());
        assertThrows(UnsupportedOperationException.class, () -> view.events().clear());
        assertThrows(IllegalArgumentException.class,
                () -> new EngineView(REGION, 1, 3, 1, Map.of(), List.of(gone, woke)));
        assertThrows(IllegalArgumentException.class,
                () -> new EngineView(REGION, 1, 2, 1, Map.of(), List.of(gone)));
    }

    @Test
    void anEventNamesExactlyItsParticipants() {
        assertEquals(PIECE, ShipEvent.split(3, HULL, PIECE).other().orElseThrow());
        assertEquals(HULL, ShipEvent.joined(4, HULL, PIECE).ship());
        assertEquals(REGION, ShipEvent.moved(5, HULL, REGION).destination().orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> ShipEvent.split(1, HULL, HULL));
        assertThrows(IllegalArgumentException.class, () -> ShipEvent.of(1, HULL, Kind.JOINED));
        assertThrows(IllegalArgumentException.class, () -> ShipEvent.of(1, HULL, Kind.CHANGED_WORLD));
        assertThrows(IllegalArgumentException.class, () -> ShipEvent.of(-1, HULL, Kind.STORED));
        assertThrows(IllegalArgumentException.class,
                () -> new ShipEvent(1, HULL, Kind.WOKE, Optional.of(PIECE), Optional.empty()));
    }
}

package dev.voidcraft.model.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TractorShipSettingsTest {

    @Test
    void theDefaultsAreTheSpecsAndStoreNothing() {
        TractorShipSettings settings = TractorShipSettings.defaults();
        assertEquals(TractorTuning.DEFAULT_AUTO_LEVEL, settings.level());
        assertTrue(settings.isDefault());
        assertTrue(new TractorShipSettings.EmitterSwitches(false, Optional.empty(), false).isDefault());
        assertFalse(new TractorShipSettings.EmitterSwitches(false, Optional.of(true), false).isDefault());
    }

    @Test
    void cellsAndCatchesComeOutInOneOrderAndDefaultSwitchesAreDropped() {
        Map<BlockCell, TractorShipSettings.EmitterSwitches> switches = new LinkedHashMap<>();
        switches.put(new BlockCell(3, 0, 0), new TractorShipSettings.EmitterSwitches(true, Optional.empty(), false));
        switches.put(new BlockCell(1, 2, 0), new TractorShipSettings.EmitterSwitches(false, Optional.empty(), false));
        switches.put(new BlockCell(1, 0, 5), new TractorShipSettings.EmitterSwitches(false, Optional.of(false), true));
        Map<ShipKey, TractorMode> catches = new LinkedHashMap<>();
        catches.put(new ShipKey(9), TractorMode.DOCK);
        catches.put(new ShipKey(2), TractorMode.PULL);
        TractorShipSettings settings = new TractorShipSettings(TractorAutoLevel.AUTO_CATCH, switches, catches);
        assertEquals(List.of(new BlockCell(1, 0, 5), new BlockCell(3, 0, 0)),
                List.copyOf(settings.switches().keySet()));
        assertEquals(List.of(new ShipKey(2), new ShipKey(9)), List.copyOf(settings.catches().keySet()));
        assertFalse(settings.isDefault());
    }

    @Test
    void aCatchListIsBoundedAndNeverReleases() {
        Map<ShipKey, TractorMode> catches = new LinkedHashMap<>();
        for (int index = 0; index <= TractorShipSettings.MAXIMUM_CATCHES; index++) {
            catches.put(new ShipKey(index + 1), TractorMode.PULL);
        }
        assertThrows(IllegalArgumentException.class,
                () -> new TractorShipSettings(TractorAutoLevel.AUTO_CATCH, Map.of(), catches));
        assertThrows(IllegalArgumentException.class, () -> new TractorShipSettings(TractorAutoLevel.AUTO_CATCH,
                Map.of(), Map.of(new ShipKey(1), TractorMode.RELEASE)));
    }
}

package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class VsShipRecordTest {

    @Test
    void aNewRecordStartsUntrackedSoTheAdapterMustPublishDiscovery() {
        VsShipRecord record = new VsShipRecord(
                new ShipKey(1L),
                7L,
                new DimensionKey("minecraft", "overworld"),
                2,
                new TickStamp(0L));

        assertEquals(ShipLifecycleState.UNTRACKED, record.state());
        assertEquals(ShipEpoch.INITIAL, record.handle().epoch());
    }

    @Test
    void aResidencyHoldLastsToItsLastTickAndAnotherReplacesIt() {
        VsShipRecord record = new VsShipRecord(new ShipKey(1L), 7L, new DimensionKey("minecraft", "overworld"), 2,
                new TickStamp(0L));
        BlockRegion one = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(3, 3, 3));
        BlockRegion two = BlockRegion.between(new BlockCell(5, 0, 0), new BlockCell(9, 3, 3));

        assertEquals(Optional.empty(), record.heldRegion(0));
        record.holdResident(one, 40);
        assertEquals(Optional.of(one), record.heldRegion(40));
        record.holdResident(two, 50);
        assertEquals(Optional.of(two), record.heldRegion(50));
        assertEquals(Optional.empty(), record.heldRegion(51));
        assertEquals(Optional.empty(), record.heldRegion(50), "a lapsed hold does not come back");
    }
}

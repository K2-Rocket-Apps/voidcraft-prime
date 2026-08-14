package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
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
}

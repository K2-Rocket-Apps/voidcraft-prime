package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RecentHostilityTest {

    @Test
    @DisplayName("a hull hit or a shield impact counts as under fire for 20 s, and only for the ship that took it")
    void window() {
        Map<ShipKey, TickStamp> shields = new HashMap<>();
        RecentHostility evidence = new RecentHostility(ship -> Optional.ofNullable(shields.get(ship)));
        assertFalse(evidence.hostileEvidence(SHIP.ship(), new TickStamp(1000)));
        DroneRig rig = new DroneRig();
        evidence.onDamageCommitted(rig.plan(DroneRig.PLATING, new BlockCell(1, 0, 1)), new TickStamp(1000));
        assertTrue(evidence.hostileEvidence(SHIP.ship(), new TickStamp(1000 + DroneThreatPort.UNDER_FIRE_TICKS)));
        assertFalse(evidence.hostileEvidence(SHIP.ship(),
                new TickStamp(1001 + DroneThreatPort.UNDER_FIRE_TICKS)));
        assertFalse(evidence.hostileEvidence(DroneRig.OTHER.ship(), new TickStamp(1000)));
        shields.put(DroneRig.OTHER.ship(), new TickStamp(5000));
        assertTrue(evidence.hostileEvidence(DroneRig.OTHER.ship(), new TickStamp(5100)));
        assertFalse(evidence.hostileEvidence(DroneRig.OTHER.ship(), new TickStamp(5401)));
    }
}

package dev.voidcraft.replication.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import org.junit.jupiter.api.Test;

class ThrusterPlumeAnchorsTest {

    @Test
    void massEditsKeepAnAnchorButNewIncarnationsAndEngineMappingsReplaceIt() {
        var anchors = new ThrusterPlumeAnchors();
        ShipHandle first = new ShipHandle(new ShipKey(7), ShipEpoch.INITIAL);
        ModelPoint initial = new ModelPoint(-28700000.21, 128.21, 12300000.21);
        ModelPoint snapped = new ModelPoint(-28700000.25, 128.25, 12300000.25);
        ModelPoint changed = new ModelPoint(-28699996, 128, 12300003);
        assertEquals(snapped, anchors.origin(first, 42L, initial, 0L));
        assertEquals(snapped, anchors.origin(first, 42L, changed, 5L));
        assertEquals(changed, anchors.origin(first, 43L, changed, 10L));
        ShipHandle reloaded = new ShipHandle(first.ship(), new ShipEpoch(2));
        assertEquals(snapped, anchors.origin(reloaded, 43L, initial, 15L));
        anchors.forget(first.ship());
        assertEquals(changed, anchors.origin(reloaded, 43L, changed, 20L));
        anchors.prune(20 + dev.voidcraft.model.propulsion.ThrusterPlumeCadence.CLIENT_STALE_TICKS + 1);
        assertEquals(false, anchors.has(first.ship()), "expired ships retain no origin entry");
    }
}

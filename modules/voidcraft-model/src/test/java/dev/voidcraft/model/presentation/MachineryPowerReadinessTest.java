package dev.voidcraft.model.presentation;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerDegradeReason;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MachineryPowerReadinessTest {

    private static final ShipKey SHIP = new ShipKey(7);
    private static final ComponentKey KEY = new ComponentKey(11);

    @Test
    void idleAttachedLoadCanBeAvailableWithoutPublishingFakeThrust() {
        assertTrue(ready(PowerPublishedView.empty(SHIP, 1), allocation(1, PowerDegradeReason.NONE)));
    }

    @Test
    void unknownDirtyWrongOwnerAndStaleAllocationFailClosed() {
        assertFalse(ready(null, allocation(1, PowerDegradeReason.NONE)));
        assertFalse(ready(PowerPublishedView.empty(SHIP, 2), allocation(1, PowerDegradeReason.NONE)));
        assertFalse(ready(PowerPublishedView.empty(new ShipKey(8), 1),
                allocation(1, PowerDegradeReason.NONE)));
        assertFalse(ready(PowerPublishedView.empty(SHIP, 1), null));
    }

    private static PowerAllocationView allocation(long version, PowerDegradeReason degrade) {
        return new PowerAllocationView(SHIP, version, degrade, Map.of(), Map.of(),
                Map.of(KEY, new PowerConsumerShare(0, 0, PowerPriority.values()[0], PowerShedReason.NONE)),
                Map.of(), 0);
    }

    private static boolean ready(PowerPublishedView published, PowerAllocationView allocated) {
        Class<?> type = assertDoesNotThrow(() -> Class.forName(
                "dev.voidcraft.model.presentation.MachineryPowerReadiness"));
        return (boolean) assertDoesNotThrow(() -> type.getMethod("available", ShipKey.class,
                ComponentKey.class, PowerPublishedView.class, PowerAllocationView.class)
                .invoke(null, SHIP, KEY, published, allocated));
    }
}

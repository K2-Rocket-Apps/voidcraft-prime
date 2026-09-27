package dev.voidcraft.model.power;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0068's fix for PROPULSION OFFLINE flickering with the stick: an idle load's fraction is
 * whether it could have been fed, not a vacuous 1.0.
 */
class PowerConsumerShareIdleTest {

    @Test
    @DisplayName("an idle load the allocation named no reason for is fed")
    void idleAndFedIsFull() {
        assertEquals(1.0, new PowerConsumerShare(0, 0, PowerPriority.NORMAL, PowerShedReason.NONE).fraction());
    }

    @Test
    @DisplayName("an idle load cut off, supply-starved or refused is starved whatever it asked for")
    void idleAndShedIsZero() {
        for (PowerShedReason reason : PowerShedReason.values()) {
            if (reason != PowerShedReason.NONE) {
                assertEquals(0.0, new PowerConsumerShare(0, 0, PowerPriority.NORMAL, reason).fraction(), reason.name());
            }
        }
    }

    @Test
    @DisplayName("a load with demand still reads served over demanded")
    void demandedIsServedOverDemand() {
        assertEquals(0.25, new PowerConsumerShare(400, 100, PowerPriority.NORMAL, PowerShedReason.PRIORITY).fraction());
        assertEquals(1.0, new PowerConsumerShare(400, 400, PowerPriority.NORMAL, PowerShedReason.NONE).fraction());
    }
}

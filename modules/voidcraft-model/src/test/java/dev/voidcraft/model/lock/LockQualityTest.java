package dev.voidcraft.model.lock;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class LockQualityTest {
    @Test
    void rejectsOutOfRangeValues() {
        assertThrows(IllegalArgumentException.class, () -> new LockQuality(-1));
        assertThrows(IllegalArgumentException.class, () -> new LockQuality(1001));
    }

    @Test
    void noneIsLostAndFullIsNot() {
        assertTrue(LockQuality.NONE.isLost());
        assertFalse(LockQuality.FULL.isLost());
    }
}

package dev.voidcraft.domain.content.structure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BlockBoxTest {

    @Test
    @DisplayName("a box is inclusive on both ends and its volume is a long")
    void inclusive() {
        BlockBox box = new BlockBox(-1, 0, 2, 1, 3, 2);
        assertTrue(box.contains(-1, 0, 2));
        assertTrue(box.contains(1, 3, 2));
        assertFalse(box.contains(2, 3, 2));
        assertFalse(box.contains(0, -1, 2));
        assertEquals(3L * 4L * 1L, box.volume());
        assertEquals(257L * 257L * 257L, new BlockBox(-128, -128, -128, 128, 128, 128).volume());
    }

    @Test
    @DisplayName("a box with a maximum below its minimum is refused")
    void inverted() {
        assertThrows(IllegalArgumentException.class, () -> new BlockBox(1, 0, 0, 0, 0, 0));
    }
}

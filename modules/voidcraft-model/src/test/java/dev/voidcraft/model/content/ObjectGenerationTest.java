package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ObjectGenerationTest {

    @Test
    @DisplayName("generations 1 and 2 are implemented, the newest is 2, and nothing else is")
    void supported() {
        assertTrue(ObjectGeneration.isSupported(ObjectGeneration.G1));
        assertTrue(ObjectGeneration.isSupported(ObjectGeneration.G2));
        assertEquals(ObjectGeneration.G2, ObjectGeneration.LATEST);
        for (int unsupported : new int[] {0, 3, 99, -1, Integer.MAX_VALUE}) {
            assertFalse(ObjectGeneration.isSupported(unsupported), "generation " + unsupported);
        }
    }
}

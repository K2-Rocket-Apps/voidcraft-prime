package dev.voidcraft.model.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

class WorldVectorTest {
    @Test
    void minusSubtractsComponentwise() {
        WorldVector a = new WorldVector(5, 3, 1);
        WorldVector b = new WorldVector(2, 1, 1);
        assertEquals(new WorldVector(3, 2, 0), a.minus(b));
    }

    @Test
    void dotMultipliesAndSumsComponents() {
        WorldVector a = new WorldVector(1, 2, 3);
        WorldVector b = new WorldVector(4, 5, 6);
        assertEquals(32.0, a.dot(b), 1e-9);
    }
}

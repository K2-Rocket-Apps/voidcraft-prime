package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.Test;

final class CollisionResponseTest {
    private static final WorldVector NORMAL = new WorldVector(-1, 0, 0);

    @Test
    void geometryAndResponseMustAgree() {
        assertEquals(CollisionResponse.MEASURED, CollisionResponse.classify(30,
                new WorldVector(-29, 0, 0), new WorldVector(28, 0, 0), NORMAL, false, false));
        assertEquals(CollisionResponse.NO_RESPONSE, CollisionResponse.classify(30,
                WorldVector.ZERO, WorldVector.ZERO, NORMAL, false, true));
        assertEquals(CollisionResponse.UNEXPLAINED_RESPONSE, CollisionResponse.classify(30,
                new WorldVector(-29, 0, 0), new WorldVector(-28, 0, 0), NORMAL, false, false));
        assertEquals(CollisionResponse.NON_DAMAGING_REST, CollisionResponse.classify(0.01,
                new WorldVector(-0.1, 0, 0), WorldVector.ZERO, NORMAL, false, true));
    }
}

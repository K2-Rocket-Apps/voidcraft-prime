package dev.voidcraft.adapter.fabric.client.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class DecompressionClientStateTest {

    @AfterEach
    void reset() {
        DecompressionClientState.reset();
    }

    @Test
    void staleAndDuplicateVersionsCannotReplaceNewerServerState() {
        assertTrue(DecompressionClientState.accept(30L, projection(4L)));
        assertFalse(DecompressionClientState.accept(30L, projection(4L)));
        assertFalse(DecompressionClientState.accept(30L, projection(3L)));
        assertEquals(4L, DecompressionClientState.state(30L).orElseThrow().stateVersion());
    }

    @Test
    void roleClearAndReconnectResetEraseRetainedTopology() {
        DecompressionClientState.accept(30L, projection(4L));
        DecompressionClientState.clear(30L);
        assertTrue(DecompressionClientState.state(30L).isEmpty());

        DecompressionClientState.accept(30L, projection(4L));
        DecompressionClientState.reset();
        assertTrue(DecompressionClientState.state(30L).isEmpty());
    }

    @Test
    void knownShipIdsReflectsAcceptedAndClearedShips() {
        assertTrue(DecompressionClientState.knownShipIds().isEmpty());

        DecompressionClientState.accept(30L, projection(4L));
        DecompressionClientState.accept(31L, projection(1L));
        assertEquals(Set.of(30L, 31L), DecompressionClientState.knownShipIds());

        DecompressionClientState.clear(30L);
        assertEquals(Set.of(31L), DecompressionClientState.knownShipIds());

        DecompressionClientState.reset();
        assertTrue(DecompressionClientState.knownShipIds().isEmpty());
    }

    private static DecompressionShipProjection projection(long version) {
        return new DecompressionShipProjection(
                true,
                version,
                2L,
                false,
                "",
                List.of(),
                List.of(),
                List.of(),
                0,
                0,
                0,
                0,
                false);
    }
}

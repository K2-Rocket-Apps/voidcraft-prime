package dev.voidcraft.adapter.vs.client.ships;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** ADR-0145: a removal of a ship the client does not hold is skipped, and the rest of the batch still applies. */
class VsClientShipRemovalsTest {

    @Test
    void aHeldShipIsRemoved() {
        assertTrue(VsClientShipRemovals.apply(4, true));
    }

    @Test
    void aShipTheClientNeverHeldIsSkippedAndCounted() {
        long before = VsClientShipRemovals.skipped();
        assertFalse(VsClientShipRemovals.apply(6, false));
        assertEquals(before + 1, VsClientShipRemovals.skipped());
    }

    @Test
    void oneUnknownIdNoLongerStrandsTheShipsAfterIt() {
        // The playtest's despawn: three ships this client was never sent, announced in one removal with one it holds.
        Set<Long> held = new TreeSet<>(List.of(9L, 10L));
        List<Long> removal = List.of(6L, 7L, 8L, 9L);
        List<Long> removed = new ArrayList<>();
        for (long id : removal) {
            // Valkyrien Skies' loop calls removeShip for each id; the mixin decides each one before it runs.
            if (VsClientShipRemovals.apply(id, held.contains(id))) {
                held.remove(id);
                removed.add(id);
            }
        }
        assertEquals(List.of(9L), removed);
        assertEquals(Set.of(10L), held);
    }
}

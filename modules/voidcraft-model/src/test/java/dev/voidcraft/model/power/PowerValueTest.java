package dev.voidcraft.model.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PowerValueTest {

    @Test
    @DisplayName("ids refuse zero so an uninitialised field cannot pass")
    void idsRefuseZero() {
        assertThrows(IllegalArgumentException.class, () -> new PowerNodeId(0L));
        assertThrows(IllegalArgumentException.class, () -> new PowerEdgeId(0L));
        assertThrows(IllegalArgumentException.class, () -> new PowerNetworkId(0L));
        assertEquals(9L, PowerNodeId.ofComponent(new ComponentKey(9L)).value());
    }

    @Test
    @DisplayName("edges canonicalise endpoints and do not conduct when open, damaged, or zero")
    void edgeConductionAndCanonicalisation() {
        PowerNodeId high = new PowerNodeId(8L);
        PowerNodeId low = new PowerNodeId(3L);
        PowerEdge swapped = new PowerEdge(new PowerEdgeId(1L), high, low, 10, true, false);
        assertEquals(low, swapped.a());
        assertEquals(high, swapped.b());
        assertTrue(swapped.conducting());
        assertFalse(swapped.withEnabled(false).conducting());
        assertFalse(swapped.withDamaged(true).conducting());
        assertFalse(swapped.withCapacity(0).conducting());
        assertThrows(
                IllegalArgumentException.class,
                () -> new PowerEdge(new PowerEdgeId(2L), low, low, 1, true, false));
    }

    @Test
    @DisplayName("a damaged node does not conduct")
    void damagedNodeDoesNotConduct() {
        PowerNode node = new PowerNode(
                new PowerNodeId(1L),
                new ShipKey(1L),
                new BlockCell(0, 0, 0),
                PowerNodeRole.CONDUIT,
                0,
                false);
        assertTrue(node.conducting());
        assertFalse(node.withDamaged(true).conducting());
    }

    @Test
    @DisplayName("checksums ignore network ids and insertion order")
    void checksumIgnoresNetworkIds() {
        PowerChecksum left = PowerChecksum.ofGroups(List.of(
                Set.of(new PowerNodeId(2L), new PowerNodeId(1L)),
                Set.of(new PowerNodeId(3L))));
        PowerChecksum right = PowerChecksum.ofGroups(List.of(
                Set.of(new PowerNodeId(3L)),
                Set.of(new PowerNodeId(1L), new PowerNodeId(2L))));
        assertEquals(left, right);
        assertEquals("1,2|3", left.fingerprint());
    }

    @Test
    @DisplayName("staleness keys compare ship, epoch, and topology version")
    void stalenessKeysAreExact() {
        PowerJobStalenessKey key = new PowerJobStalenessKey(
                new ShipKey(1L), ShipEpoch.INITIAL, 4L);
        assertTrue(key.matches(new PowerJobStalenessKey(new ShipKey(1L), ShipEpoch.INITIAL, 4L)));
        assertFalse(key.matches(new PowerJobStalenessKey(new ShipKey(1L), ShipEpoch.INITIAL, 5L)));
        assertFalse(key.matches(
                new PowerJobStalenessKey(new ShipKey(1L), ShipEpoch.INITIAL.next(), 4L)));
    }

    @Test
    @DisplayName("allocation is not solvable against an ownership-invalid view")
    void allocationRefusesInvalidOwnership() {
        PowerPublishedView invalid = new PowerPublishedView(
                new ShipKey(1L),
                1L,
                false,
                false,
                java.util.Map.of(),
                java.util.Map.of(),
                java.util.Map.of(),
                java.util.Map.of(),
                java.util.Map.of());
        assertFalse(PowerAllocationContract.solvable(invalid));
        PowerPublishedView dirty = new PowerPublishedView(
                new ShipKey(1L),
                1L,
                true,
                true,
                java.util.Map.of(),
                java.util.Map.of(),
                java.util.Map.of(),
                java.util.Map.of(),
                java.util.Map.of());
        assertFalse(PowerAllocationContract.solvable(dirty));
        assertTrue(PowerAllocationContract.solvable(PowerPublishedView.empty(new ShipKey(1L), 1L)));
    }

    @Test
    @DisplayName("a published view refuses a node claimed by two networks")
    void publishedViewRefusesDuplicateMembership() {
        PowerNodeId generator = new PowerNodeId(1L);
        PowerNetworkId left = new PowerNetworkId(1L);
        PowerNetworkId right = new PowerNetworkId(2L);
        PowerNodeContribution contribution =
                new PowerNodeContribution(PowerNodeRole.GENERATOR, 10, new BlockCell(0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new PowerPublishedView(
                new ShipKey(1L),
                1L,
                true,
                false,
                java.util.Map.of(generator, left),
                java.util.Map.of(left, List.of(generator), right, List.of(generator)),
                java.util.Map.of(
                        left, new PowerNetworkAggregates(left, 10, 0, 0, 0, 0, 1),
                        right, new PowerNetworkAggregates(right, 10, 0, 0, 0, 0, 1)),
                java.util.Map.of(),
                java.util.Map.of(generator, contribution)));
    }

    @Test
    @DisplayName("a conducting network flow cannot carry isolated demand")
    void conductingFlowRefusesIsolatedWatts() {
        assertThrows(IllegalArgumentException.class, () -> new PowerNetworkFlow(
                new PowerNetworkId(1L), 10, 0, 0, 0, 0, 10));
    }
}

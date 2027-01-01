package dev.voidcraft.adapter.engine.client.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.hull.CellBox;
import dev.voidcraft.model.hull.HullView;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.hull.ShipId;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

final class ClientShipStoreTest {
    private static final ShipId A = new ShipId(10, 20);
    private static final ShipId B = new ShipId(10, 21);
    private static final int P = ShipBand.ORIGIN_XZ;
    private static final CellBox BOX = new CellBox(P, 1280, P, P, 1280, P);
    private final ClientShipStore store = new ClientShipStore(1);

    private static HullView view(ShipId id, long number, int incarnation, int version) {
        return new HullView(id, number, incarnation, version, version, BOX, Map.of());
    }

    @Test
    void twoShipsAtOneAddressHaveDifferentConnectionAndPermanentNumbers() {
        store.appear(1, 1, view(A, 2, 0, 5));
        store.appear(1, 2, view(B, 1, 0, 5));
        assertEquals(Optional.of(A), store.resolve(1, 1));
        assertEquals(Optional.of(B), store.permanent(1));
        assertEquals(Optional.of(A), store.permanent(2));
        assertTrue(store.update(1, 2, 5, view(B, 1, 0, 6)));
        assertEquals(5, store.view(A).orElseThrow().hullVersion());
        assertEquals(6, store.view(B).orElseThrow().hullVersion());
    }

    @Test
    void staleVisitCannotChangeTheCurrentHullOrRewindTime() {
        assertTrue(store.bundle(1, 100, 0));
        store.appear(1, 1, view(A, 10, 0, 5));
        store.moveTo(2);
        assertFalse(store.bundle(1, 202, 3));
        assertFalse(store.update(1, 1, 5, view(A, 10, 0, 6)));
        assertFalse(store.leave(1, 1));
        assertEquals(3, store.dropped());
        assertEquals(5, store.view(A).orElseThrow().hullVersion());
        assertTrue(store.bundle(2, 101, 50_000_000));
        assertEquals(99, store.time(50_000_000), 1e-9);
        assertThrows(IllegalArgumentException.class, () -> store.moveTo(1));
    }

    @Test
    void versionGapRequestsOneSnapshotAndAnOldSnapshotCannotUndoAnEdit() {
        store.appear(1, 1, view(A, 10, 0, 5));
        assertFalse(store.update(1, 1, 7, view(A, 10, 0, 8)));
        assertFalse(store.update(1, 1, 8, view(A, 10, 0, 9)));
        assertEquals(Optional.of(A), store.request());
        assertTrue(store.request().isEmpty());
        assertFalse(store.snapshot(1, 1, view(A, 10, 0, 4)));
        assertEquals(5, store.view(A).orElseThrow().hullVersion());
        assertTrue(store.snapshot(1, 1, view(A, 10, 0, 9)));
        assertTrue(store.update(1, 1, 9, view(A, 10, 0, 10)));
        assertFalse(store.update(1, 1, 9, view(A, 10, 0, 10)));
        assertTrue(store.request().isEmpty());
    }

    @Test
    void collisionOfAnyOfTheThreeNamesFailsWithoutPartiallyReplacingAView() {
        store.appear(1, 1, view(A, 10, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> store.appear(1, 1, view(B, 11, 0, 0)));
        assertThrows(IllegalArgumentException.class, () -> store.appear(1, 2, view(B, 10, 0, 0)));
        assertThrows(IllegalArgumentException.class, () -> store.appear(1, 2, view(A, 11, 0, 0)));
        assertTrue(store.resolve(1, 2).isEmpty());
        assertTrue(store.permanent(11).isEmpty());
        assertTrue(store.view(B).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> store.update(1, 1, 0, view(B, 10, 0, 1)));
        assertThrows(IllegalArgumentException.class, () -> store.snapshot(1, 1, view(A, 11, 0, 1)));
        assertEquals(Optional.of(A), store.resolve(1, 1));
    }

    @Test
    void aNewIncarnationRequiresASnapshotAndRetiresEarlierUpdates() {
        store.appear(1, 1, view(A, 10, 2, 5));
        assertFalse(store.update(1, 1, 5, view(A, 10, 3, 6)));
        assertEquals(Optional.of(A), store.request());
        assertTrue(store.snapshot(1, 1, view(A, 10, 3, 6)));
        assertFalse(store.snapshot(1, 1, view(A, 10, 2, 12)));
        assertFalse(store.update(1, 1, 6, view(A, 10, 2, 7)));
        assertEquals(3, store.view(A).orElseThrow().incarnation());
        assertTrue(store.request().isEmpty());
    }

    @Test
    void leaveRetiresTheWireNumberAndPendingRequestsUntilANewConnection() {
        store.appear(1, 1, view(A, 10, 0, 0));
        store.update(1, 1, 2, view(A, 10, 0, 3));
        assertTrue(store.leave(1, 1));
        assertTrue(store.resolve(1, 1).isEmpty());
        assertTrue(store.permanent(10).isEmpty());
        assertTrue(store.view(A).isEmpty());
        assertTrue(store.request().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> store.appear(1, 1, view(B, 11, 0, 0)));
        ClientShipStore reconnect = new ClientShipStore(1);
        reconnect.appear(1, 1, view(B, 11, 0, 0));
        assertEquals(Optional.of(B), reconnect.resolve(1, 1));
    }
}

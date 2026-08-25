package dev.voidcraft.model.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CompartmentValueTest {

    private static final ShipKey SHIP = new ShipKey(7L);

    @Test
    @DisplayName("region keys floor-divide cells, including negative coordinates")
    void regionKeyFloorDivision() {
        assertEquals(new RegionKey(0, 0, 0), RegionKey.of(new BlockCell(0, 0, 0)));
        assertEquals(new RegionKey(0, 0, 0), RegionKey.of(new BlockCell(7, 7, 7)));
        assertEquals(new RegionKey(1, 0, 0), RegionKey.of(new BlockCell(8, 0, 0)));
        assertEquals(new RegionKey(-1, -1, -1), RegionKey.of(new BlockCell(-1, -1, -1)));
        assertEquals(new RegionKey(-1, 0, 0), RegionKey.of(new BlockCell(-8, 0, 0)));
        assertEquals(new RegionKey(-2, 0, 0), RegionKey.of(new BlockCell(-9, 0, 0)));
    }

    @Test
    @DisplayName("cell index and cellAt round-trip every cell of a region")
    void regionIndexRoundTrip() {
        RegionKey region = new RegionKey(-3, 2, 5);
        for (int index = 0; index < RegionKey.CELLS; index++) {
            BlockCell cell = region.cellAt(index);
            assertEquals(region, RegionKey.of(cell), "cell " + cell);
            assertEquals(index, RegionKey.indexOf(cell), "cell " + cell);
        }
        assertThrows(IllegalArgumentException.class, () -> region.cellAt(-1));
        assertThrows(IllegalArgumentException.class, () -> region.cellAt(RegionKey.CELLS));
    }

    @Test
    @DisplayName("region state is immutable and shares the all-air instance")
    void regionStateImmutability() {
        RegionState air = RegionState.allAir();
        assertSame(air, RegionState.allAir());
        assertEquals(0, air.nonAirCount());
        assertTrue(air.empty());

        RegionState one = air.with(3, CellState.SOLID);
        assertEquals(1, one.nonAirCount());
        assertEquals(CellState.SOLID, one.stateAt(3));
        assertEquals(CellState.AIR, air.stateAt(3));
        assertSame(one, one.with(3, CellState.SOLID));

        RegionState back = one.with(3, CellState.AIR);
        assertTrue(back.empty());
        assertThrows(IllegalArgumentException.class, () -> air.with(512, CellState.SOLID));
    }

    @Test
    @DisplayName("region state round-trips every substance and the bulkhead flag")
    void regionStateEncodesEverySubstance() {
        RegionState state = RegionState.allAir();
        CellState[] all = {
            CellState.SOLID,
            CellState.BULKHEAD,
            CellState.DOOR_OPEN,
            CellState.DOOR_CLOSED,
            CellState.VENT,
            CellState.BREACH,
            new CellState(CellSubstance.DOOR_CLOSED, true),
        };
        for (int i = 0; i < all.length; i++) {
            state = state.with(i, all[i]);
        }
        for (int i = 0; i < all.length; i++) {
            assertEquals(all[i], state.stateAt(i), "slot " + i);
        }
        assertEquals(all.length, state.nonAirCount());
    }

    @Test
    @DisplayName("bulkhead grading is limited to solids and doors")
    void bulkheadGradeLimits() {
        assertThrows(IllegalArgumentException.class, () -> new CellState(CellSubstance.AIR, true));
        assertThrows(IllegalArgumentException.class, () -> new CellState(CellSubstance.VENT, true));
        assertThrows(
                IllegalArgumentException.class, () -> new CellState(CellSubstance.BREACH, true));
        assertEquals(
                CellSubstance.DOOR_OPEN, new CellState(CellSubstance.DOOR_OPEN, true).substance());
    }

    @Test
    @DisplayName("connector classification matches the semantic table")
    void connectorClassification() {
        assertTrue(CellSubstance.AIR.member());
        assertFalse(CellSubstance.AIR.connector());
        for (CellSubstance substance : new CellSubstance[] {
            CellSubstance.DOOR_OPEN, CellSubstance.DOOR_CLOSED,
            CellSubstance.VENT, CellSubstance.BREACH,
        }) {
            assertTrue(substance.connector(), substance.name());
            assertFalse(substance.member(), substance.name());
        }
        assertFalse(CellSubstance.SOLID.connector());
        assertFalse(CellSubstance.SOLID.member());
        assertEquals(ConnectionKind.DOOR, CellSubstance.DOOR_OPEN.connectionKind());
        assertEquals(ConnectionKind.DOOR, CellSubstance.DOOR_CLOSED.connectionKind());
        assertEquals(ConnectionKind.VENT, CellSubstance.VENT.connectionKind());
        assertEquals(ConnectionKind.BREACH, CellSubstance.BREACH.connectionKind());
        assertThrows(IllegalStateException.class, CellSubstance.SOLID::connectionKind);
        assertTrue(CellSubstance.DOOR_OPEN.openAsConnection());
        assertFalse(CellSubstance.DOOR_CLOSED.openAsConnection());
        assertTrue(CellSubstance.VENT.openAsConnection());
        assertTrue(CellSubstance.BREACH.openAsConnection());
    }

    @Test
    @DisplayName("ids must be positive")
    void idsMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> new CompartmentId(0L));
        assertThrows(IllegalArgumentException.class, () -> new ConnectionId(-1L));
        assertEquals("compartment#4", new CompartmentId(4L).toString());
        assertEquals("connection#9", new ConnectionId(9L).toString());
    }

    @Test
    @DisplayName("a connection needs two sides, sorted distinct endpoints, and open vents")
    void connectionValidation() {
        ConnectionId id = new ConnectionId(1L);
        CompartmentId a = new CompartmentId(1L);
        CompartmentId b = new CompartmentId(2L);
        CompartmentConnection door =
                new CompartmentConnection(
                        id, ConnectionKind.DOOR, false, 2,
                        List.of(new BlockCell(1, 0, 0), new BlockCell(0, 0, 0)),
                        true, List.of(b, a), false);
        assertEquals(List.of(a, b), door.endpoints());
        assertEquals(List.of(new BlockCell(0, 0, 0), new BlockCell(1, 0, 0)), door.cells());
        assertTrue(door.bulkheadCapable());

        assertThrows(
                IllegalArgumentException.class,
                () -> new CompartmentConnection(
                        id, ConnectionKind.DOOR, true, 1, List.of(new BlockCell(0, 0, 0)),
                        false, List.of(a, a), false));
        assertThrows(
                IllegalArgumentException.class,
                () -> new CompartmentConnection(
                        id, ConnectionKind.DOOR, true, 1, List.of(new BlockCell(0, 0, 0)),
                        false, List.of(a), false));
        assertThrows(
                IllegalArgumentException.class,
                () -> new CompartmentConnection(
                        id, ConnectionKind.DOOR, true, 0, List.of(), false, List.of(a, b), false));
        assertThrows(
                IllegalArgumentException.class,
                () -> new CompartmentConnection(
                        id, ConnectionKind.VENT, false, 1, List.of(new BlockCell(0, 0, 0)),
                        false, List.of(a, b), false));
        assertThrows(
                IllegalArgumentException.class,
                () -> new CompartmentConnection(
                        id, ConnectionKind.BREACH, false, 1, List.of(new BlockCell(0, 0, 0)),
                        false, List.of(a), true));
        CompartmentConnection breach =
                new CompartmentConnection(
                        id, ConnectionKind.BREACH, true, 3,
                        List.of(
                                new BlockCell(0, 0, 0),
                                new BlockCell(1, 0, 0),
                                new BlockCell(2, 0, 0)),
                        false, List.of(a), true);
        assertTrue(breach.vacuum());
    }

    @Test
    @DisplayName("aggregates refuse non-positive volume, negative boundaries, and a null anchor")
    void aggregatesValidation() {
        BlockCell anchor = new BlockCell(1, 2, 3);
        assertThrows(
                IllegalArgumentException.class,
                () -> new CompartmentAggregates(0, 0, false, anchor));
        assertThrows(
                IllegalArgumentException.class,
                () -> new CompartmentAggregates(1, -1, false, anchor));
        assertThrows(
                NullPointerException.class, () -> new CompartmentAggregates(1, 0, false, null));
        CompartmentAggregates aggregates = new CompartmentAggregates(4, 18, true, anchor);
        assertTrue(aggregates.breached());
        assertEquals(anchor, aggregates.anchorCell(),
                "ADR-0032 D5 rebinding needs the anchor to survive publication");
    }

    @Test
    @DisplayName("the checksum is independent of insertion order and sensitive to members")
    void checksumCanonicalisation() {
        BlockCell m1 = new BlockCell(1, 0, 0);
        BlockCell m2 = new BlockCell(2, 0, 0);
        BlockCell m3 = new BlockCell(5, 5, 5);
        BlockCell door = new BlockCell(3, 0, 0);

        CompartmentChecksum forward = CompartmentChecksum.builder()
                .compartment(List.of(m1, m2), 10, false)
                .compartment(List.of(m3), 6, true)
                .connection(ConnectionKind.DOOR, true, List.of(door), List.of(m1, m3), false)
                .build();
        CompartmentChecksum shuffled = CompartmentChecksum.builder()
                .connection(ConnectionKind.DOOR, true, List.of(door), List.of(m3, m1), false)
                .compartment(List.of(m3), 6, true)
                .compartment(List.of(m2, m1), 10, false)
                .build();
        assertEquals(forward, shuffled);

        CompartmentChecksum different = CompartmentChecksum.builder()
                .compartment(List.of(m1), 10, false)
                .compartment(List.of(m3), 6, true)
                .connection(ConnectionKind.DOOR, true, List.of(door), List.of(m1, m3), false)
                .build();
        assertNotEquals(forward, different);

        CompartmentChecksum closedDoor = CompartmentChecksum.builder()
                .compartment(List.of(m1, m2), 10, false)
                .compartment(List.of(m3), 6, true)
                .connection(ConnectionKind.DOOR, false, List.of(door), List.of(m1, m3), false)
                .build();
        assertNotEquals(forward, closedDoor);

        CompartmentChecksum wrongBoundary = CompartmentChecksum.builder()
                .compartment(List.of(m1, m2), 11, false)
                .compartment(List.of(m3), 6, true)
                .connection(ConnectionKind.DOOR, true, List.of(door), List.of(m1, m3), false)
                .build();
        assertNotEquals(forward, wrongBoundary);

        CompartmentChecksum wrongBreach = CompartmentChecksum.builder()
                .compartment(List.of(m1, m2), 10, true)
                .compartment(List.of(m3), 6, true)
                .connection(ConnectionKind.DOOR, true, List.of(door), List.of(m1, m3), false)
                .build();
        assertNotEquals(forward, wrongBreach);
    }

    @Test
    @DisplayName("a staleness key matches only the identical ship, epoch, and version")
    void stalenessMatching() {
        CompartmentJobStalenessKey key =
                new CompartmentJobStalenessKey(SHIP, ShipEpoch.INITIAL, 3L);
        assertTrue(key.matches(new CompartmentJobStalenessKey(SHIP, ShipEpoch.INITIAL, 3L)));
        assertFalse(key.matches(new CompartmentJobStalenessKey(SHIP, ShipEpoch.INITIAL, 4L)));
        assertFalse(
                key.matches(new CompartmentJobStalenessKey(SHIP, ShipEpoch.INITIAL.next(), 3L)));
        assertFalse(
                key.matches(new CompartmentJobStalenessKey(new ShipKey(8L), ShipEpoch.INITIAL, 3L)));
        assertThrows(
                IllegalArgumentException.class,
                () -> new CompartmentJobStalenessKey(SHIP, ShipEpoch.INITIAL, 0L));
    }

    @Test
    @DisplayName("a published view refuses a connection endpoint it does not contain")
    void viewValidation() {
        CompartmentId known = new CompartmentId(1L);
        CompartmentId unknown = new CompartmentId(2L);
        Map<CompartmentId, CompartmentAggregates> compartments =
                Map.of(known, new CompartmentAggregates(8, 24, false, new BlockCell(0, 0, 0)));
        ConnectionId breach = new ConnectionId(1L);
        Map<ConnectionId, CompartmentConnection> connections = Map.of(
                breach,
                new CompartmentConnection(
                        breach, ConnectionKind.BREACH, true, 1,
                        List.of(new BlockCell(0, 0, 0)), false, List.of(unknown), true));
        assertThrows(
                IllegalArgumentException.class,
                () -> new CompartmentPublishedView(
                        SHIP, 1L, true, false, compartments, connections,
                        CompartmentLookup.empty()));

        CompartmentPublishedView view = CompartmentPublishedView.empty(SHIP, 1L);
        assertTrue(view.compartments().isEmpty());
        assertTrue(view.connections().isEmpty());
        assertEquals(Optional.empty(), view.lookup().compartmentAt(new BlockCell(0, 0, 0)));
    }

    @Test
    @DisplayName("a snapshot copies its region map and reports its size")
    void snapshotValidation() {
        RegionState state = RegionState.allAir().with(0, CellState.SOLID);
        CompartmentSnapshot snapshot = new CompartmentSnapshot(
                SHIP, 5L, Map.of(new RegionKey(0, 0, 0), state));
        assertEquals(1, snapshot.size());
        assertThrows(
                IllegalArgumentException.class,
                () -> new CompartmentSnapshot(SHIP, 0L, Map.of()));
    }
}

package dev.voidcraft.domain.atmosphere;

import static dev.voidcraft.domain.atmosphere.CompartmentTestSupport.converge;
import static dev.voidcraft.domain.atmosphere.CompartmentTestSupport.grid;
import static dev.voidcraft.domain.atmosphere.CompartmentTestSupport.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.space.BlockCell;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The solid/seal/passable/door/vent/bulkhead/breach/vacuum semantics, executable.
 *
 * <p>Every rule is pinned against the offline oracle, which is the from-scratch reading of the
 * same semantics. The incremental engines are then proved against the oracle separately, so
 * these tests are the single place the meaning of a compartment is decided.
 */
class CompartmentSemanticsTest {

    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);

    @Test
    @DisplayName("a sealed hollow box is one compartment with its interior volume and surface")
    void sealedBox() {
        CompartmentGrid grid = grid();
        FullFloodOracle oracle = attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.hollowBox(ORIGIN, 6, 5, 4, CellState.SOLID), oracle);
        CompartmentPublishedView view = converge(oracle);
        assertEquals(1, view.compartments().size());
        CompartmentAggregates room = view.compartments().values().iterator().next();
        assertEquals(4 * 3 * 2, room.volumeCells());
        assertEquals(2 * (4 * 3 + 4 * 2 + 3 * 2), room.boundaryFaces());
        assertFalse(room.breached());
        assertTrue(view.connections().isEmpty());
    }

    @Test
    @DisplayName("an interior may span regions no block ever stored")
    void interiorSpansImplicitRegions() {
        CompartmentGrid grid = grid();
        FullFloodOracle oracle = attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.hollowBox(ORIGIN, 24, 24, 24, CellState.SOLID), oracle);
        CompartmentPublishedView view = converge(oracle);
        assertEquals(1, view.compartments().size());
        assertEquals(
                22 * 22 * 22,
                view.compartments().values().iterator().next().volumeCells());
        BlockCell deepInside = new BlockCell(12, 12, 12);
        assertTrue(grid.bounds().orElseThrow().contains(
                dev.voidcraft.model.atmosphere.RegionKey.of(deepInside)));
        assertFalse(grid.stored(dev.voidcraft.model.atmosphere.RegionKey.of(deepInside)));
        assertTrue(view.lookup().compartmentAt(deepInside).isPresent());
    }

    @Test
    @DisplayName("open space is vacuum: no hull, no compartments")
    void openSpaceIsVacuum() {
        CompartmentGrid grid = grid();
        FullFloodOracle oracle = attach(grid);
        write(grid, ORIGIN, CellState.SOLID, oracle);
        write(grid, new BlockCell(4, 0, 0), CellState.SOLID, oracle);
        CompartmentPublishedView view = converge(oracle);
        assertTrue(view.compartments().isEmpty());
        assertTrue(view.connections().isEmpty());
    }

    @Test
    @DisplayName("a closed outer door is a connection to vacuum and does not breach the room")
    void closedOuterDoor() {
        CompartmentGrid grid = grid();
        FullFloodOracle oracle = attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.hollowBox(ORIGIN, 5, 5, 5, CellState.SOLID), oracle);
        write(grid, new BlockCell(0, 2, 2), CellState.DOOR_CLOSED, oracle);
        CompartmentPublishedView view = converge(oracle);
        assertEquals(1, view.compartments().size());
        assertEquals(1, view.connections().size());
        CompartmentConnection door = view.connections().values().iterator().next();
        assertEquals(ConnectionKind.DOOR, door.kind());
        assertFalse(door.open());
        assertTrue(door.vacuum());
        assertEquals(1, door.areaCells());
        assertEquals(1, door.endpoints().size());
        assertFalse(view.compartments().values().iterator().next().breached());

        write(grid, new BlockCell(0, 2, 2), CellState.DOOR_OPEN, oracle);
        CompartmentPublishedView opened = converge(oracle);
        assertEquals(1, opened.compartments().size());
        assertTrue(opened.connections().values().iterator().next().open());
        assertTrue(opened.compartments().values().iterator().next().breached());
    }

    @Test
    @DisplayName("a door between two rooms connects them without merging them")
    void doorBetweenRooms() {
        CompartmentGrid grid = grid();
        FullFloodOracle oracle = attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.roomGrid(ORIGIN, 2, 1, 1), oracle);
        CompartmentPublishedView view = converge(oracle);
        assertEquals(2, view.compartments().size());
        assertEquals(1, view.connections().size());
        CompartmentConnection door = view.connections().values().iterator().next();
        assertEquals(2, door.endpoints().size());
        assertFalse(door.vacuum());
        assertFalse(door.open());
        for (CompartmentAggregates room : view.compartments().values()) {
            assertEquals(27, room.volumeCells());
        }

        write(grid, new BlockCell(4, 2, 2), CellState.DOOR_OPEN, oracle);
        CompartmentPublishedView opened = converge(oracle);
        assertEquals(2, opened.compartments().size());
        assertTrue(opened.connections().values().iterator().next().open());
        for (CompartmentAggregates room : opened.compartments().values()) {
            assertFalse(room.breached());
        }
    }

    @Test
    @DisplayName("removing a shared wall merges the rooms and makes their door dormant")
    void removedWallMergesAndSilencesTheDoor() {
        CompartmentGrid grid = grid();
        FullFloodOracle oracle = attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.roomGrid(ORIGIN, 2, 1, 1), oracle);
        write(grid, new BlockCell(4, 1, 1), CellState.AIR, oracle);
        CompartmentPublishedView view = converge(oracle);
        assertEquals(1, view.compartments().size());
        assertEquals(27 + 27 + 1, view.compartments().values().iterator().next().volumeCells());
        assertTrue(view.connections().isEmpty());
    }

    @Test
    @DisplayName("a breach keeps the compartment and connects it to vacuum")
    void breachKeepsTheCompartment() {
        CompartmentGrid grid = grid();
        FullFloodOracle oracle = attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.hollowBox(ORIGIN, 5, 5, 5, CellState.SOLID), oracle);
        write(grid, new BlockCell(4, 2, 2), CellState.BREACH, oracle);
        CompartmentPublishedView view = converge(oracle);
        assertEquals(1, view.compartments().size());
        CompartmentAggregates room = view.compartments().values().iterator().next();
        assertEquals(27, room.volumeCells());
        assertTrue(room.breached());
        CompartmentConnection breach = view.connections().values().iterator().next();
        assertEquals(ConnectionKind.BREACH, breach.kind());
        assertTrue(breach.open());
        assertTrue(breach.vacuum());
    }

    @Test
    @DisplayName("deconstructing a hull wall to air dissolves the room into vacuum")
    void deconstructedWallDissolvesTheRoom() {
        CompartmentGrid grid = grid();
        FullFloodOracle oracle = attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.hollowBox(ORIGIN, 5, 5, 5, CellState.SOLID), oracle);
        write(grid, new BlockCell(4, 2, 2), CellState.AIR, oracle);
        CompartmentPublishedView view = converge(oracle);
        assertTrue(view.compartments().isEmpty());
        assertEquals(Optional.empty(), view.lookup().compartmentAt(new BlockCell(2, 2, 2)));
    }

    @Test
    @DisplayName("a vent is a permanent open connection between rooms")
    void ventBetweenRooms() {
        CompartmentGrid grid = grid();
        FullFloodOracle oracle = attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.roomGrid(ORIGIN, 2, 1, 1), oracle);
        write(grid, new BlockCell(4, 2, 2), CellState.SOLID, oracle);
        write(grid, new BlockCell(4, 3, 3), CellState.VENT, oracle);
        CompartmentPublishedView view = converge(oracle);
        assertEquals(2, view.compartments().size());
        assertEquals(1, view.connections().size());
        CompartmentConnection vent = view.connections().values().iterator().next();
        assertEquals(ConnectionKind.VENT, vent.kind());
        assertTrue(vent.open());
        assertEquals(2, vent.endpoints().size());
    }

    @Test
    @DisplayName("nested cavities are distinct compartments with no connections")
    void nestedCavities() {
        CompartmentGrid grid = grid();
        FullFloodOracle oracle = attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.nestedShells(ORIGIN, 3), oracle);
        CompartmentPublishedView view = converge(oracle);
        assertEquals(3, view.compartments().size());
        assertTrue(view.connections().isEmpty());
    }

    @Test
    @DisplayName("a checkerboard interior is many single-cell compartments")
    void checkerboardInterior() {
        CompartmentGrid grid = grid();
        FullFloodOracle oracle = attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.checkerboard(ORIGIN, 7), oracle);
        CompartmentPublishedView view = converge(oracle);
        assertEquals(CompartmentFixtures.checkerboardCompartments(7), view.compartments().size());
        for (CompartmentAggregates cell : view.compartments().values()) {
            assertEquals(1, cell.volumeCells());
            assertEquals(6, cell.boundaryFaces());
        }
    }

    @Test
    @DisplayName("bulkhead grading changes nothing topological")
    void bulkheadGradingHasNoTopologicalEffect() {
        CompartmentGrid plain = grid();
        FullFloodOracle plainOracle = attach(plain);
        CompartmentTestSupport.apply(
                plain, CompartmentFixtures.hollowBox(ORIGIN, 5, 4, 4, CellState.SOLID),
                plainOracle);
        plainOracle.drain(CompartmentTestSupport.BIG_BUDGET);

        CompartmentGrid graded = grid();
        FullFloodOracle gradedOracle = attach(graded);
        CompartmentTestSupport.apply(
                graded, CompartmentFixtures.hollowBox(ORIGIN, 5, 4, 4, CellState.BULKHEAD),
                gradedOracle);
        gradedOracle.drain(CompartmentTestSupport.BIG_BUDGET);

        assertEquals(plainOracle.checksum(), gradedOracle.checksum());
    }

    @Test
    @DisplayName("a doorway cluster is one connection with the cluster's area")
    void doorwayClusterArea() {
        CompartmentGrid grid = grid();
        FullFloodOracle oracle = attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.roomGrid(ORIGIN, 2, 1, 1), oracle);
        write(grid, new BlockCell(4, 1, 2), CellState.DOOR_CLOSED, oracle);
        CompartmentPublishedView view = converge(oracle);
        assertEquals(1, view.connections().size());
        CompartmentConnection door = view.connections().values().iterator().next();
        assertEquals(2, door.areaCells());
        assertFalse(door.open());

        write(grid, new BlockCell(4, 1, 2), CellState.DOOR_OPEN, oracle);
        CompartmentPublishedView mixed = converge(oracle);
        assertTrue(mixed.connections().values().iterator().next().open());
    }

    @Test
    @DisplayName("a one-cell pocket is a compartment")
    void oneCellPocket() {
        CompartmentGrid grid = grid();
        FullFloodOracle oracle = attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.hollowBox(ORIGIN, 3, 3, 3, CellState.SOLID), oracle);
        CompartmentPublishedView view = converge(oracle);
        assertEquals(1, view.compartments().size());
        CompartmentAggregates pocket = view.compartments().values().iterator().next();
        assertEquals(1, pocket.volumeCells());
        assertEquals(6, pocket.boundaryFaces());
        Optional<CompartmentId> member = view.lookup().compartmentAt(new BlockCell(1, 1, 1));
        assertTrue(member.isPresent());
        assertEquals(Optional.empty(), view.lookup().compartmentAt(ORIGIN));
        assertEquals(Optional.empty(), view.lookup().compartmentAt(new BlockCell(9, 9, 9)));
    }

    private static FullFloodOracle attach(CompartmentGrid grid) {
        FullFloodOracle oracle = new FullFloodOracle();
        oracle.attach(grid);
        return oracle;
    }
}

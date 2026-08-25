package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.DoorControlMode;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #28's production wiring: real blocks and real component state become ADR-0032
 * compartments, and every fixture is held to the same offline oracle the prototype engines are.
 */
class CompartmentTopologySystemTest {

    private static final ShipKey SHIP = new ShipKey(28L);
    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);

    /** A 9x5x5 hull split by an internal wall at x=4; each room's interior is 3x3x3. */
    private static AtmosphereScenario twoRoomHull() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 9, 5, 5, AtmosphereTypes.HULL_PLATING);
        for (int y = 0; y < 5; y++) {
            for (int z = 0; z < 5; z++) {
                scenario.world.place(SHIP, new BlockCell(4, y, z), AtmosphereTypes.HULL_PLATING);
            }
        }
        scenario.extent(ORIGIN, new BlockCell(8, 4, 4));
        return scenario;
    }

    @Test
    @DisplayName("hull plating produces one sealed compartment whose volume matches the oracle")
    void hullPlatingSealsARoom() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(5, 4, 3));
        scenario.admit();

        CompartmentPublishedView view = scenario.settle();

        assertEquals(1, view.compartments().size());
        CompartmentAggregates room = view.compartments().values().iterator().next();
        assertEquals(4 * 3 * 2, room.volumeCells());
        assertFalse(room.breached());
        assertTrue(view.connections().isEmpty());
        assertFalse(view.dirty());
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("an unregistered solid block seals exactly like plating")
    void unknownBlocksSeal() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(
                SHIP, ORIGIN, 6, 5, 4, new BlockTypeId("minecraft", "deepslate_tiles"));
        scenario.extent(ORIGIN, new BlockCell(5, 4, 3));
        scenario.admit();

        CompartmentPublishedView view = scenario.settle();

        assertEquals(1, view.compartments().size());
        assertEquals(4 * 3 * 2, view.compartments().values().iterator().next().volumeCells());
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("a permeable fitting stays part of the room it stands in")
    void permeableFittingsAreMembers() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.world.place(
                SHIP, new BlockCell(2, 2, 2), new BlockTypeId("minecraft", "torch"));
        scenario.extent(ORIGIN, new BlockCell(5, 4, 3));
        scenario.admit();

        CompartmentPublishedView view = scenario.settle();

        assertEquals(1, view.compartments().size());
        assertEquals(4 * 3 * 2, view.compartments().values().iterator().next().volumeCells());
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("a vent block publishes a permanently open connection between two rooms")
    void ventsConnectRooms() {
        AtmosphereScenario scenario = twoRoomHull();
        scenario.world.place(SHIP, new BlockCell(4, 2, 2), AtmosphereTypes.ATMOSPHERE_VENT);
        scenario.admit();

        CompartmentPublishedView view = scenario.settle();

        assertEquals(2, view.compartments().size());
        assertEquals(1, view.connections().size());
        CompartmentConnection vent = view.connections().values().iterator().next();
        assertEquals(ConnectionKind.VENT, vent.kind());
        assertTrue(vent.open());
        assertEquals(1, vent.areaCells());
        assertEquals(2, vent.endpoints().size());
        assertFalse(vent.vacuum());
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("a door block alone classifies closed until a component says otherwise")
    void doorsAreClosedUntilCommanded() {
        AtmosphereScenario scenario = twoRoomHull();
        scenario.world.place(SHIP, new BlockCell(4, 2, 2), AtmosphereTypes.PRESSURE_DOOR);
        scenario.admit();

        CompartmentPublishedView view = scenario.settle();

        assertEquals(2, view.compartments().size());
        CompartmentConnection door = view.connections().values().iterator().next();
        assertEquals(ConnectionKind.DOOR, door.kind());
        assertFalse(door.open());
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("commanding a door open flips conductance and never moves membership")
    void doorToggleKeepsMembership() {
        AtmosphereScenario scenario = twoRoomHull();
        BlockCell doorCell = new BlockCell(4, 2, 2);
        scenario.world.place(SHIP, doorCell, AtmosphereTypes.PRESSURE_DOOR);
        scenario.admit();
        scenario.settle();
        var door = scenario.placeDoor(doorCell, false);
        CompartmentPublishedView closed = scenario.settle();
        Set<CompartmentId> before = closed.compartments().keySet();

        scenario.system.setDoor(scenario.handle, door, true, scenario.world.tick()).orElseThrow();
        CompartmentPublishedView opened = scenario.settle();

        assertEquals(before, opened.compartments().keySet());
        assertEquals(2, opened.compartments().size());
        assertTrue(opened.connections().values().iterator().next().open());
        scenario.assertMatchesOracle();

        scenario.system.setDoor(scenario.handle, door, false, scenario.world.tick()).orElseThrow();
        CompartmentPublishedView reclosed = scenario.settle();
        assertEquals(before, reclosed.compartments().keySet());
        assertFalse(reclosed.connections().values().iterator().next().open());
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("a blast door keeps its bulkhead grading and still seals like plating")
    void blastDoorsAreBulkheadGraded() {
        AtmosphereScenario scenario = twoRoomHull();
        BlockCell doorCell = new BlockCell(4, 2, 2);
        scenario.world.place(SHIP, doorCell, AtmosphereTypes.BLAST_DOOR);
        scenario.admit();
        scenario.settle();

        assertTrue(scenario.system.grid(SHIP).orElseThrow().stateAt(doorCell).bulkhead());
        var door = scenario.placeDoor(doorCell, true);
        scenario.settle();
        assertTrue(scenario.system.grid(SHIP).orElseThrow().stateAt(doorCell).bulkhead());
        CompartmentConnection connection = scenario.system.published(SHIP).orElseThrow()
                .connections().values().iterator().next();
        assertEquals(List.of(doorCell), connection.cells());
        assertTrue(connection.bulkheadCapable());
        assertEquals(
                CellSubstance.DOOR_OPEN,
                scenario.system.grid(SHIP).orElseThrow().substanceAt(doorCell));
        assertEquals(2, scenario.system.published(SHIP).orElseThrow().compartments().size());
        scenario.system.setDoorControl(
                scenario.handle,
                door,
                scenario.registry.get(door, SHIP).orElseThrow().revision(),
                new DoorExtension(false, DoorControlMode.AUTOMATIC),
                scenario.world.tick()).orElseThrow();
        CompartmentPublishedView closed = scenario.settle();
        assertTrue(scenario.system.grid(SHIP).orElseThrow().stateAt(doorCell).bulkhead());
        assertFalse(closed.connections().values().iterator().next().open());
        DoorExtension persisted = (DoorExtension) scenario.registry
                .get(door, SHIP).orElseThrow().extension().orElseThrow();
        assertEquals(DoorControlMode.AUTOMATIC, persisted.controlMode());
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("a committed hull removal mints a breach, and the room keeps its identity")
    void damageMintsABreach() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(5, 4, 3));
        scenario.admit();
        CompartmentPublishedView sealed = scenario.settle();
        CompartmentId room = sealed.compartments().keySet().iterator().next();

        BlockCell hole = new BlockCell(0, 2, 2);
        blowHole(scenario, hole);
        CompartmentPublishedView breached = scenario.settle();

        assertEquals(
                CellSubstance.BREACH,
                scenario.system.grid(SHIP).orElseThrow().substanceAt(hole));
        assertTrue(breached.compartments().containsKey(room), "the breached room keeps its id");
        assertTrue(breached.compartments().get(room).breached());
        assertEquals(1, breached.connections().size());
        CompartmentConnection breach = breached.connections().values().iterator().next();
        assertEquals(ConnectionKind.BREACH, breach.kind());
        assertTrue(breach.open());
        assertTrue(breach.vacuum());
        assertEquals(List.of(hole), breach.cells());
        assertFalse(breach.bulkheadCapable());
        assertEquals(List.of(hole), scenario.system.breachCells(SHIP));
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("a hand-mined wall is authored air, and the room merges with the exterior")
    void authoredRemovalDissolvesTheRoom() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(5, 4, 3));
        scenario.admit();
        assertEquals(1, scenario.settle().compartments().size());

        scenario.world.authoredEdit(scenario.handle, new BlockCell(0, 2, 2), BlockTypeId.AIR);
        CompartmentPublishedView opened = scenario.settle();

        assertTrue(opened.compartments().isEmpty(), "an opened hull is exterior, not a room");
        assertTrue(scenario.system.breachCells(SHIP).isEmpty());
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("a breach that conducts between nothing dissolves back into air")
    void dormantBreachesDissolve() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        // A machine block standing inside the room, entirely surrounded by that room's air.
        BlockCell fitting = new BlockCell(2, 2, 1);
        scenario.world.place(SHIP, fitting, new BlockTypeId("voidcraft", "power_conduit"));
        scenario.extent(ORIGIN, new BlockCell(5, 4, 3));
        scenario.admit();
        CompartmentPublishedView before = scenario.settle();
        assertEquals(4 * 3 * 2 - 1, before.compartments().values().iterator().next().volumeCells());

        blowHole(scenario, fitting);
        CompartmentPublishedView after = scenario.settle();

        assertEquals(
                CellSubstance.AIR, scenario.system.grid(SHIP).orElseThrow().substanceAt(fitting));
        assertTrue(scenario.system.breachCells(SHIP).isEmpty());
        assertEquals(1, after.compartments().size());
        assertEquals(4 * 3 * 2, after.compartments().values().iterator().next().volumeCells());
        assertTrue(after.connections().isEmpty());
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("repairing the hull retires the breach and reseals the room")
    void repairHealsTheBreach() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(5, 4, 3));
        scenario.admit();
        scenario.settle();
        BlockCell hole = new BlockCell(0, 2, 2);
        blowHole(scenario, hole);
        assertTrue(scenario.settle().compartments().values().iterator().next().breached());

        scenario.world.authoredEdit(scenario.handle, hole, AtmosphereTypes.HULL_PLATING);
        CompartmentPublishedView repaired = scenario.settle();

        assertEquals(1, repaired.compartments().size());
        assertFalse(repaired.compartments().values().iterator().next().breached());
        assertTrue(repaired.connections().isEmpty());
        assertTrue(scenario.system.breachCells(SHIP).isEmpty());
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("a two-layer hull reports no breach until the inner layer goes too")
    void partialPenetrationIsNotABreach() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 8, 7, 6, AtmosphereTypes.HULL_PLATING);
        scenario.world.placeBox(
                SHIP, new BlockCell(1, 1, 1), 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(7, 6, 5));
        scenario.admit();
        CompartmentPublishedView sealed = scenario.settle();
        assertEquals(1, sealed.compartments().size());

        blowHole(scenario, new BlockCell(0, 3, 3));
        CompartmentPublishedView outer = scenario.settle();
        assertFalse(outer.compartments().values().iterator().next().breached());
        assertTrue(scenario.system.breachCells(SHIP).isEmpty());

        blowHole(scenario, new BlockCell(1, 3, 3));
        CompartmentPublishedView inner = scenario.settle();
        assertTrue(inner.compartments().values().iterator().next().breached());
        assertEquals(List.of(new BlockCell(1, 3, 3)), scenario.system.breachCells(SHIP));
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("a plan that removes both hull layers publishes one breach of that area")
    void multiCellBreachKeepsItsArea() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 8, 7, 6, AtmosphereTypes.HULL_PLATING);
        scenario.world.placeBox(
                SHIP, new BlockCell(1, 1, 1), 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(7, 6, 5));
        scenario.admit();
        scenario.settle();

        blowHole(scenario, new BlockCell(0, 3, 3), new BlockCell(1, 3, 3));
        CompartmentPublishedView view = scenario.settle();

        assertEquals(1, view.connections().size());
        CompartmentConnection breach = view.connections().values().iterator().next();
        assertEquals(ConnectionKind.BREACH, breach.kind());
        assertEquals(2, breach.areaCells());
        assertTrue(breach.vacuum());
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("an unreadable chunk defers the job instead of skipping its cells")
    void nonResidentRegionsDefer() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(5, 4, 3));
        scenario.world.makeNonResident(new BlockCell(3, 3, 3));
        scenario.admit();

        for (int pass = 0; pass < 4; pass++) {
            scenario.world.advanceTick();
            AtmosphereTickResult result =
                    scenario.system.applyStructureEvents(
                            scenario.world.tick(), AtmosphereScenario.CELL_BUDGET);
            scenario.system.pumpTopology();
            assertTrue(result.deferred() > 0 || result.sampled() == 0);
        }
        assertTrue(scenario.system.pendingCells(SHIP) > 0L, "unread rows stay queued");
        assertTrue(
                scenario.system.published(SHIP).orElseThrow().dirty(),
                "a half-built mirror is never a solvable view");

        scenario.world.clearNonResident();
        CompartmentPublishedView view = scenario.settle();
        assertEquals(1, view.compartments().size());
        scenario.assertMatchesOracle();
    }

    @Test
    @DisplayName("an idle ship samples nothing and publishes nothing")
    void idleShipsCostNothing() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(5, 4, 3));
        scenario.admit();
        scenario.settle();

        for (int tick = 0; tick < 32; tick++) {
            scenario.world.advanceTick();
            AtmosphereTickResult result = scenario.system.applyStructureEvents(
                    scenario.world.tick(), AtmosphereScenario.CELL_BUDGET);
            assertEquals(0, result.sampled());
            assertEquals(0, result.writes());
            CompartmentTickResult pumped = scenario.system.pumpTopology();
            assertEquals(0, pumped.syncVisits());
        }
    }

    @Test
    @DisplayName("last cause and backlog name what dirtied the mirror")
    void diagnosticsNameTheCause() {
        AtmosphereScenario scenario = new AtmosphereScenario(SHIP);
        scenario.world.placeBox(SHIP, ORIGIN, 6, 5, 4, AtmosphereTypes.HULL_PLATING);
        scenario.extent(ORIGIN, new BlockCell(5, 4, 3));
        scenario.admit();
        assertTrue(scenario.system.lastCause(SHIP).orElseThrow().wholeShip());
        scenario.settle();
        assertEquals(0L, scenario.system.pendingCells(SHIP));

        scenario.world.authoredEdit(scenario.handle, new BlockCell(2, 2, 2), BlockTypeId.AIR);
        CompartmentCause cause = scenario.system.lastCause(SHIP).orElseThrow();
        assertEquals(
                dev.voidcraft.model.topology.InvalidationSource.AUTHORED_BLOCK_EDIT,
                cause.source());
        assertFalse(cause.wholeShip());
        assertEquals(1L, scenario.system.pendingCells(SHIP), "one edited cell, one queued cell");
    }

    private static void blowHole(AtmosphereScenario scenario, BlockCell... cells) {
        List<BlockMutation> mutations = new java.util.ArrayList<>();
        for (BlockCell cell : cells) {
            mutations.add(new BlockMutation.RemoveBlock(cell));
        }
        // Damage commits its blocks without a structure event and observes the plan instead.
        scenario.world.silentEdit(SHIP, mutations);
        scenario.system.onDamageCommitted(
                new DamagePlan(
                        DamagePlan.SCHEMA_VERSION,
                        scenario.handle,
                        1L,
                        1L,
                        DamageKind.RAY,
                        "test-hit",
                        mutations,
                        List.of(),
                        EnergyAccount.afterShield(10, 0, 1000),
                        new SplitObservation(PartitionVerdict.CONNECTED, 0, 1),
                        List.of(cells),
                        List.of(),
                        false),
                scenario.world.tick());
    }
}

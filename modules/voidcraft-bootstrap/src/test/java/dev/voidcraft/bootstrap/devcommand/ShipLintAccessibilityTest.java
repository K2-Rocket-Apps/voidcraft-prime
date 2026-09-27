package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.model.atmosphere.AirlockPhase;
import dev.voidcraft.model.atmosphere.AirlockShipView;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.atmosphere.AirlockStall;
import dev.voidcraft.model.atmosphere.AirlockStatus;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.PressureInterlock;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRoles;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ShipLintAccessibilityTest {

    private static final ShipKey SHIP = new ShipKey(1);
    private static final CompartmentId LOCK = new CompartmentId(1);
    private static final CompartmentId INTERIOR = new CompartmentId(2);
    private static final CompartmentId ISOLATED = new CompartmentId(3);
    private static final ConnectionId EXTERIOR_DOOR = new ConnectionId(1);
    private static final ConnectionId INTERIOR_DOOR = new ConnectionId(2);
    private static final BlockCell REACHABLE_CELL = new BlockCell(5, 0, 1);
    private static final BlockCell ISOLATED_CELL = new BlockCell(20, 0, 1);

    @Test
    void unreachableConsoleFailsAtItsOwnCell() {
        var findings = ShipLintAccessibility.check(topology(), Optional.of(airlocks()),
                List.of(station(1, REACHABLE_CELL), station(2, ISOLATED_CELL)));

        var failure = findings.stream().filter(f -> f.code().equals("access.station_unreachable"))
                .findFirst().orElseThrow();
        assertEquals(ShipLintSeverity.FAIL, failure.severity());
        assertEquals(ISOLATED_CELL, failure.cell().orElseThrow());
        assertTrue(findings.stream().noneMatch(f -> f.code().equals("access.station_unreachable")
                && f.cell().equals(Optional.of(REACHABLE_CELL))));
    }

    @Test
    void closedDoorIsPotentiallyWalkableButVentCannotBeAnAirlockDoor() {
        var reachable = ShipLintAccessibility.check(topology(), Optional.of(airlocks()),
                List.of(station(1, REACHABLE_CELL)));
        assertTrue(reachable.stream().allMatch(f -> f.severity() == ShipLintSeverity.PASS),
                reachable.toString());

        var vent = topology(ConnectionKind.VENT);
        var blocked = ShipLintAccessibility.check(vent, Optional.of(airlocks()),
                List.of(station(1, REACHABLE_CELL)));
        assertTrue(blocked.stream().anyMatch(f -> f.code().equals("access.no_airlock")));
    }

    @Test
    void fixtureWithoutInteriorGetsExplicitWarning() {
        var findings = ShipLintAccessibility.check(
                CompartmentPublishedView.empty(SHIP, 1), Optional.empty(),
                List.of(station(1, REACHABLE_CELL)));
        assertEquals(ShipLintSeverity.WARN, findings.get(0).severity());
        assertEquals("access.no_interior", findings.get(0).code());
    }

    private static StationDescriptor station(long id, BlockCell cell) {
        return new StationDescriptor(new StationId(id), SHIP, StationRoles.HELM,
                cell, ControlSharing.EXCLUSIVE);
    }

    private static AirlockShipView airlocks() {
        AirlockStatus status = new AirlockStatus(new ComponentKey(1), new BlockCell(0, 0, 1),
                AirlockPhase.IDLE, AirlockSide.INTERIOR, AirlockStall.NONE,
                Optional.of(LOCK), Optional.of(INTERIOR), Optional.of(INTERIOR_DOOR),
                Optional.of(EXTERIOR_DOOR), 0, 0, 0, 0, 0, 0,
                PressureInterlock.notEvaluated());
        return new AirlockShipView(SHIP, 1, List.of(status), 0, false);
    }

    private static CompartmentPublishedView topology() {
        return topology(ConnectionKind.DOOR);
    }

    private static CompartmentPublishedView topology(ConnectionKind betweenRooms) {
        Map<CompartmentId, CompartmentAggregates> rooms = Map.of(
                LOCK, new CompartmentAggregates(5, 20, false, new BlockCell(0, 0, 0)),
                INTERIOR, new CompartmentAggregates(5, 20, false, new BlockCell(5, 0, 0)),
                ISOLATED, new CompartmentAggregates(5, 20, false, new BlockCell(20, 0, 0)));
        Map<ConnectionId, CompartmentConnection> doors = Map.of(
                EXTERIOR_DOOR, new CompartmentConnection(EXTERIOR_DOOR, ConnectionKind.DOOR,
                        false, 1, List.of(new BlockCell(-1, 0, 0)), false,
                        List.of(LOCK), true),
                INTERIOR_DOOR, new CompartmentConnection(INTERIOR_DOOR, betweenRooms,
                        betweenRooms != ConnectionKind.DOOR, 1,
                        List.of(new BlockCell(2, 0, 0)), false,
                        List.of(LOCK, INTERIOR), false));
        return new CompartmentPublishedView(SHIP, 1, true, false, rooms, doors,
                cell -> Optional.ofNullable(Map.of(
                        new BlockCell(0, 0, 0), LOCK,
                        new BlockCell(5, 0, 0), INTERIOR,
                        new BlockCell(20, 0, 0), ISOLATED).get(cell)));
    }
}

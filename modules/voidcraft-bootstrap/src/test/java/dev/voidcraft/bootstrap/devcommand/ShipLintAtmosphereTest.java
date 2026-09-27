package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.model.atmosphere.AirlockShipView;
import dev.voidcraft.model.atmosphere.AirlockPhase;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.atmosphere.AirlockStall;
import dev.voidcraft.model.atmosphere.AirlockStatus;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentLookup;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.PressureInterlock;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ShipLintAtmosphereTest {

    private static final ShipKey SHIP = new ShipKey(1);
    private static final CompartmentId ROOM = new CompartmentId(1);
    private static final CompartmentId SECOND_ROOM = new CompartmentId(2);
    private static final BlockCell ROOM_CELL = new BlockCell(10, 20, 30);
    private static final BlockCell SECOND_CELL = new BlockCell(40, 20, 30);

    @Test
    void unfurnishedFixtureWarnsInsteadOfClaimingASealFailure() {
        List<ShipLintFinding> findings = ShipLintAtmosphere.check(
                CompartmentPublishedView.empty(SHIP, 1), Map.of(),
                Optional.of(AirlockShipView.empty(SHIP, 1)));

        assertTrue(findings.stream().anyMatch(f -> f.code().equals("atmosphere.absent")
                && f.severity() == ShipLintSeverity.WARN));
        assertTrue(findings.stream().noneMatch(f -> f.severity() == ShipLintSeverity.FAIL));
    }

    @Test
    void breachedRoomReportsItsAnchorCell() {
        CompartmentPublishedView view = view(Map.of(
                ROOM, new CompartmentAggregates(20, 40, true, ROOM_CELL)), Map.of());

        ShipLintFinding finding = ShipLintAtmosphere.check(view, status(ROOM),
                Optional.of(AirlockShipView.empty(SHIP, 1))).stream()
                .filter(f -> f.code().equals("atmosphere.unsealed"))
                .findFirst().orElseThrow();

        assertEquals(ShipLintSeverity.FAIL, finding.severity());
        assertEquals(ROOM_CELL, finding.cell().orElseThrow());
    }

    @Test
    void roomWithoutLifeSupportReportsItsAnchorCell() {
        CompartmentPublishedView view = view(Map.of(
                ROOM, new CompartmentAggregates(20, 40, false, ROOM_CELL)), Map.of());
        Map<CompartmentId, CompartmentAtmosphereStatus> noSupport = Map.of(
                ROOM, new CompartmentAtmosphereStatus(ROOM, 20, 100_000, .21,
                        false, 0, 0, 0));

        ShipLintFinding finding = ShipLintAtmosphere.check(view, noSupport,
                Optional.of(AirlockShipView.empty(SHIP, 1))).stream()
                .filter(f -> f.code().equals("atmosphere.life_support_absent"))
                .findFirst().orElseThrow();

        assertEquals(ShipLintSeverity.FAIL, finding.severity());
        assertEquals(ROOM_CELL, finding.cell().orElseThrow());
    }

    @Test
    void twoUnconnectedRoomsReportTheUnreachableRoom() {
        CompartmentPublishedView view = view(Map.of(
                ROOM, new CompartmentAggregates(20, 40, false, ROOM_CELL),
                SECOND_ROOM, new CompartmentAggregates(20, 40, false, SECOND_CELL)), Map.of());

        ShipLintFinding finding = ShipLintAtmosphere.check(view, Map.of(
                ROOM, status(ROOM).get(ROOM),
                SECOND_ROOM, status(SECOND_ROOM).get(SECOND_ROOM)),
                Optional.of(AirlockShipView.empty(SHIP, 1))).stream()
                .filter(f -> f.code().equals("atmosphere.unreachable"))
                .findFirst().orElseThrow();

        assertEquals(ShipLintSeverity.FAIL, finding.severity());
        assertEquals(SECOND_CELL, finding.cell().orElseThrow());
    }

    @Test
    void connectedRoomsDoNotFailReachability() {
        ConnectionId door = new ConnectionId(1);
        CompartmentConnection connection = new CompartmentConnection(door, ConnectionKind.DOOR,
                false, 1, List.of(new BlockCell(25, 20, 30)), false,
                List.of(ROOM, SECOND_ROOM), false);
        CompartmentPublishedView view = view(Map.of(
                ROOM, new CompartmentAggregates(20, 40, false, ROOM_CELL),
                SECOND_ROOM, new CompartmentAggregates(20, 40, false, SECOND_CELL)),
                Map.of(door, connection));

        List<ShipLintFinding> findings = ShipLintAtmosphere.check(view, Map.of(
                ROOM, status(ROOM).get(ROOM),
                SECOND_ROOM, status(SECOND_ROOM).get(SECOND_ROOM)),
                Optional.of(AirlockShipView.empty(SHIP, 1)));

        assertTrue(findings.stream().noneMatch(f -> f.code().equals("atmosphere.unreachable")));
    }

    @Test
    void builtInteriorWithoutAnAirlockFailsAtRoomAnchor() {
        CompartmentPublishedView view = view(Map.of(
                ROOM, new CompartmentAggregates(20, 40, false, ROOM_CELL)), Map.of());

        ShipLintFinding finding = ShipLintAtmosphere.check(view, status(ROOM),
                Optional.of(AirlockShipView.empty(SHIP, 1))).stream()
                .filter(f -> f.code().equals("atmosphere.airlock_absent"))
                .findFirst().orElseThrow();

        assertEquals(ShipLintSeverity.FAIL, finding.severity());
        assertEquals(ROOM_CELL, finding.cell().orElseThrow());
    }

    @Test
    void sealedServedConnectedRoomsWithAirlockPassEveryAtmosphereCheck() {
        ConnectionId interiorDoor = new ConnectionId(1);
        ConnectionId exteriorDoor = new ConnectionId(2);
        CompartmentPublishedView topology = view(Map.of(
                ROOM, new CompartmentAggregates(20, 40, false, ROOM_CELL),
                SECOND_ROOM, new CompartmentAggregates(20, 40, false, SECOND_CELL)),
                Map.of(
                        interiorDoor, new CompartmentConnection(interiorDoor,
                                ConnectionKind.DOOR, false, 1,
                                List.of(new BlockCell(25, 20, 30)), false,
                                List.of(ROOM, SECOND_ROOM), false),
                        exteriorDoor, new CompartmentConnection(exteriorDoor,
                                ConnectionKind.DOOR, false, 1,
                                List.of(new BlockCell(9, 20, 30)), false,
                                List.of(ROOM), true)));
        AirlockStatus controller = new AirlockStatus(new ComponentKey(1), ROOM_CELL,
                AirlockPhase.IDLE, AirlockSide.INTERIOR, AirlockStall.NONE,
                Optional.of(ROOM), Optional.of(SECOND_ROOM),
                Optional.of(interiorDoor), Optional.of(exteriorDoor),
                100_000, 100_000, 0, 0, 0, 0,
                PressureInterlock.notEvaluated());

        List<ShipLintFinding> findings = ShipLintAtmosphere.check(topology, Map.of(
                ROOM, status(ROOM).get(ROOM),
                SECOND_ROOM, status(SECOND_ROOM).get(SECOND_ROOM)),
                Optional.of(new AirlockShipView(SHIP, 1, List.of(controller), 0, false)));

        assertEquals(4, findings.size(), findings.toString());
        assertTrue(findings.stream().allMatch(f ->
                f.severity() == ShipLintSeverity.PASS), findings.toString());
    }

    private static CompartmentPublishedView view(
            Map<CompartmentId, CompartmentAggregates> rooms,
            Map<ConnectionId, CompartmentConnection> connections) {
        return new CompartmentPublishedView(SHIP, 1, true, false, rooms, connections,
                CompartmentLookup.empty());
    }

    private static Map<CompartmentId, CompartmentAtmosphereStatus> status(CompartmentId id) {
        return Map.of(id, new CompartmentAtmosphereStatus(id, 20, 100_000, .21,
                false, 1, 100, 100));
    }
}

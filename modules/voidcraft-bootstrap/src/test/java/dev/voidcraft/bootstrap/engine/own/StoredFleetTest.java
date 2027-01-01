package dev.voidcraft.bootstrap.engine.own;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.hull.CellBox;
import dev.voidcraft.model.hull.HullPose;
import dev.voidcraft.model.hull.RegionId;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.persistence.hull.ShipHeader;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class StoredFleetTest {
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final int P = ShipBand.ORIGIN_XZ;

    private static ShipHeader hull(int serial, int number, int key) {
        return hull(serial, number, key, RegionId.local(SPACE), Optional.empty());
    }

    private static ShipHeader hull(int serial, int number, int key, RegionId region,
            Optional<ShipHeader.Transfer> transfer) {
        var pose = new HullPose(region, 4, 5, 6, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0);
        var extent = new CellBox(P - 1, 1280, P, P + 4, 1283, P + 3);
        return new ShipHeader(3465, new ShipId(5, serial), number, new ShipKey(key), "Comet", pose, extent, 8,
                List.of(), 1, 11, 2, 8, "test", 3, transfer, OptionalLong.empty(), Optional.empty(),
                "today", "test", 44, 5000, ShipBand.PIVOT);
    }

    @Test
    void noActiveHandleOrHostClaimComesFromReadingAHeader() throws IOException {
        var ship = hull(11, 24, 2);
        var fleet = new StoredFleet(List.of(ship));
        var plates = new StoredPlates(fleet);
        assertEquals(Set.of(24L), fleet.numbers());
        assertEquals(Optional.of(ship.key()), fleet.key(24));
        assertEquals(ShipLifecycleState.SUSPENDED, fleet.stateOf(ship.key()).orElseThrow());
        assertEquals(FaultCode.SHIP_NOT_LOADED, fleet.resolve(ship.key()).fault().orElseThrow().code());
        assertEquals(FaultCode.SHIP_UNKNOWN, fleet.resolve(new ShipKey(11)).fault().orElseThrow().code());
        assertTrue(fleet.activeShips().isEmpty());
        assertTrue(fleet.distant().get(0).handle().isEmpty());
        assertEquals(List.of(24L), plates.shipsNamedWithPrefix("Com"));
        assertTrue(plates.claimOf(24).isEmpty());
        assertFalse(plates.isShipyardChunk(SPACE, P >> 4, P >> 4));
        assertThrows(UnsupportedOperationException.class, () -> fleet.numbers().clear());
    }

    @Test
    void eachServerStartsWithAnIndependentCatalogAndRefusesDuplicateIdentities() throws IOException {
        var a = hull(11, 24, 2);
        for (var b : List.of(hull(11, 25, 3), hull(12, 24, 3), hull(12, 25, 2))) {
            assertThrows(IOException.class, () -> new StoredFleet(List.of(a, b)));
        }
        var fleet = new StoredFleet(List.of(a, hull(12, 23, 3)));
        var empty = new StoredFleet(List.of());
        assertEquals(List.of(23L, 24L), fleet.named("Comet"));
        assertTrue(empty.numbers().isEmpty());
        assertTrue(empty.distant().isEmpty());
    }

    @Test
    void aForeignSectorInTheSameDimensionCannotPublishALocalShip() {
        var local = RegionId.local(SPACE);
        var other = new RegionId(local.universe(), local.realm(), local.system(),
                new dev.voidcraft.model.space.SectorIndex(1, 0, 0), SPACE);
        var foreign = hull(11, 24, 2, other, Optional.empty());
        assertThrows(IOException.class, () -> new StoredFleet(List.of(foreign)));
    }

    @Test
    void anUnfinishedMoveRequiresRecoveryBeforeItsHullCanBeAdmitted() {
        for (var stage : ShipHeader.Stage.values()) {
            var transfer = new ShipHeader.Transfer(stage, new java.util.UUID(1, 2));
            var moving = hull(11, 24, 2, RegionId.local(SPACE), Optional.of(transfer));
            assertThrows(IOException.class, () -> new StoredFleet(List.of(moving)));
        }
    }

    @Test
    void recoveryUsesThePersistentVesselLabelEvenAfterTheCrewRenameTheShip() throws IOException {
        var ship = hull(11, 24, 2);
        var plates = new StoredPlates(new StoredFleet(List.of(ship)));
        assertEquals(List.of(ship.key()), plates.shipsLabelled("test").ships());
        assertTrue(plates.shipsLabelled("Comet").none());
        assertEquals(List.of(24L), plates.shipsNamedWithPrefix("Com"));
    }

    @Test
    void privateCoordinatesDoNotTurnIntoWorldPositions() throws IOException {
        var fleet = new StoredFleet(List.of(hull(11, 24, 2)));
        var plates = new StoredPlates(fleet);
        assertTrue(plates.shipIntersecting(SPACE, 3, 5, 6, 3, 5, 6).isPresent());
        assertTrue(plates.shipIntersecting(SPACE, 9, 5, 6, 9, 5, 6).isEmpty());
        assertTrue(plates.shipIntersecting(SPACE, P, 1280, P, P, 1280, P).isEmpty());
        assertTrue(plates.shipIntersecting(new DimensionKey("test", "other"), 3, 5, 6, 3, 5, 6).isEmpty());
    }

    @Test
    void blockAndFrameQueriesNeverWakeStorageOrInventAHostPosition() throws IOException {
        var ship = hull(11, 24, 2);
        var fleet = new StoredFleet(List.of(ship));
        var ports = new StoredShipPorts(fleet);
        var stale = new ShipHandle(ship.key(), ShipEpoch.INITIAL);
        assertEquals(FaultCode.SHIP_NOT_LOADED, ports.frameOf(stale).fault().orElseThrow().code());
        assertEquals(FaultCode.SHIP_NOT_LOADED, ports.extentOf(stale).fault().orElseThrow().code());
        var origin = new WorldPoint(4, 5, 6);
        assertTrue(ports.shipsIntersecting(WorldAabb.around(SPACE, origin, 2)).orElseThrow().isEmpty());
        assertEquals(FaultCode.REQUEST_TOO_LARGE, ports.shipsIntersecting(WorldAabb.around(SPACE, origin,
                ports.maxIntersectionEdgeMetres())).fault().orElseThrow().code());
    }
}

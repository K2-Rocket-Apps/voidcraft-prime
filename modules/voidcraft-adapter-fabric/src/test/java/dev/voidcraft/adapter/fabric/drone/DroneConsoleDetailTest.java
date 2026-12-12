package dev.voidcraft.adapter.fabric.drone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBehavior;
import dev.voidcraft.model.drone.DroneConsoleReport;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneNavigationStatus;
import dev.voidcraft.model.drone.DroneNavigationView;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DroneConsoleDetailTest {
    private static final ShipKey SHIP = new ShipKey(7);

    private static DroneConsoleReport report() {
        List<ModelPoint> points = new ArrayList<>();
        for (int i = 0; i < DroneNavigationView.MAX_POINTS; i++) {
            points.add(new ModelPoint(-28_000_000 + i, 40, 28_000_000));
        }
        var navigation = new DroneNavigationView(DroneNavigationStatus.WAITING_AIRSPACE,
                25, 3, 600, 1_200, Optional.of(points.get(20)), points);
        List<DroneConsoleReport.Unit> units = new ArrayList<>();
        for (int slot = 1; slot <= 6; slot++) {
            var drone = new DroneView(DroneId.of(SHIP, slot), new DroneBayId(slot), "Capital " + slot,
                    ComponentGrade.CAPITAL, DroneState.TRANSIT, 250, 100, 0, points.get(0), Optional.empty(),
                    0, false, Optional.empty());
            units.add(new DroneConsoleReport.Unit(drone, 600, true, List.of(), List.of(), 0, 0,
                    Optional.empty(), navigation));
        }
        return new DroneConsoleReport(SHIP, false, DroneBehavior.DEFAULT, 6, 3_200, List.of(), List.of(),
                units, List.of(), 0, List.of());
    }

    @Test
    void onlySelectedDroneDisclosesRouteAndObstructionWhileEveryStatusSurvives() {
        var source = report();
        var selected = DroneConsoleDetail.project(source, 3);
        for (int i = 0; i < source.units().size(); i++) {
            var before = source.units().get(i);
            var after = selected.units().get(i);
            assertEquals(before.drone(), after.drone());
            assertEquals(before.navigation().status(), after.navigation().status());
            assertEquals(before.navigation().waitingTicks(), after.navigation().waitingTicks());
            assertEquals(before.navigation().returnTicks(), after.navigation().returnTicks());
            assertEquals(before.navigation().expandedNodes(), after.navigation().expandedNodes());
            if (after.drone().id().slot() == 3) {
                assertEquals(2, after.navigation().route().size());
                assertEquals(before.navigation().route().get(0), after.navigation().route().get(0));
                assertEquals(before.navigation().route().get(31), after.navigation().route().get(1));
                assertEquals(before.navigation().obstruction(), after.navigation().obstruction());
            } else {
                assertTrue(after.navigation().route().isEmpty());
                assertTrue(after.navigation().obstruction().isEmpty());
            }
        }
        assertTrue(DroneConsoleDetail.project(source, -1).units().stream()
                .allMatch(unit -> unit.navigation().route().isEmpty() && unit.navigation().obstruction().isEmpty()));
        assertEquals(32, source.units().get(0).navigation().route().size(), "the source is never mutated");
    }

    @Test
    void compressionPreservesTurnsReversalsAndThePrefixEndpoint() {
        var a = new ModelPoint(0, 0, 0);
        var b = new ModelPoint(1, 0, 0);
        var c = new ModelPoint(2, 0, 0);
        var d = new ModelPoint(2, 1, 0);
        var e = new ModelPoint(2, 2, 0);
        var f = new ModelPoint(2, 1, 0);
        var g = new ModelPoint(3, 1, 0);
        assertEquals(List.of(a, c, e, f, g), DroneConsoleDetail.corners(List.of(a, b, c, d, e, f, g)));
    }

    @Test
    void detailSubscriptionRequiresTheLiveMenuAndAttendedShip() {
        var request = new DroneConsoleDetail.Request(4, SHIP.value(), 6);
        assertTrue(DroneConsoleDetail.permitted(request, 4, Optional.of(SHIP)));
        assertFalse(DroneConsoleDetail.permitted(request, 5, Optional.of(SHIP)));
        assertFalse(DroneConsoleDetail.permitted(request, 4, Optional.of(new ShipKey(8))));
        assertFalse(DroneConsoleDetail.permitted(request, 4, Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new DroneConsoleDetail.Request(4, 7, 0));
        assertThrows(IllegalArgumentException.class, () -> new DroneConsoleDetail.Request(4, 7, DroneId.SLOTS));
        assertEquals(15, new DroneConsoleDetail.Request(4, 7, 15).slot(), "IDs use slots, not bay-list indices");
        assertEquals(-1, new DroneConsoleDetail.Request(4, 7, -1).slot());
    }

    @Test
    void updatesAreCoalescedBoundedAndRateLimitedWithImmediateUnsubscribe() {
        var inbox = new DroneConsoleDetail.Inbox();
        UUID player = new UUID(0, 1);
        for (int i = 0; i < 10_000; i++) {
            inbox.offer(player, new DroneConsoleDetail.Request(4, 7, i % 6 + 1));
        }
        assertEquals(1, inbox.size());
        assertEquals(4, inbox.peek(player).slot());
        for (int i = 2; i < 1_000; i++) {
            inbox.offer(new UUID(0, i), new DroneConsoleDetail.Request(4, 7, 1));
        }
        assertEquals(DroneConsoleDetail.MAX_PENDING_PLAYERS, inbox.size());
        inbox.offer(player, new DroneConsoleDetail.Request(4, 7, -1));
        assertEquals(-1, inbox.take(player).slot(), "existing participants can replace even when full");
        inbox.retain(Set.of(new UUID(0, 2)));
        assertEquals(1, inbox.size());
        assertTrue(DroneConsoleDetail.due(Long.MIN_VALUE, 1, 1));
        assertFalse(DroneConsoleDetail.due(10, 11, 1));
        assertTrue(DroneConsoleDetail.due(10, 15, 1));
        assertTrue(DroneConsoleDetail.due(10, 11, -1));
        inbox.offer(player, new DroneConsoleDetail.Request(4, 7, -1));
        assertEquals(-1, inbox.peek(player).slot());
        inbox.offer(player, new DroneConsoleDetail.Request(4, 7, 3));
        assertNull(inbox.takeDue(player, 10, 11), "the latest replacement is throttled atomically");
        assertEquals(3, inbox.peek(player).slot(), "a deferred replacement remains queued");
        assertEquals(3, inbox.takeDue(player, 10, 15).slot());
    }
}

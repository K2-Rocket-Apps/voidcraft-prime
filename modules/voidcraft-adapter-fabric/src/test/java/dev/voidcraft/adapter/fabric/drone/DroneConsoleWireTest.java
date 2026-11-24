package dev.voidcraft.adapter.fabric.drone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBehavior;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneConsoleReport;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneNavigationStatus;
import dev.voidcraft.model.drone.DroneNavigationView;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.drone.RepairPriorityTier;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import io.netty.buffer.Unpooled;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class DroneConsoleWireTest {
    private static final ShipKey SHIP = new ShipKey(7);
    private static final RepairTaskId TASK = new RepairTaskId(888);
    private static final DroneId DRONE = DroneId.of(SHIP, 2);
    private static final List<RepairMaterial> STOCK = List.of(new RepairMaterial(new BlockTypeId("v", "plate"), 9));

    private static DroneConsoleReport report() {
        var d = new DroneView(DRONE, new DroneBayId(3), "Return 2", ComponentGrade.CAPITAL, DroneState.HOLDING,
                212, 32, 9, new ModelPoint(-12.4, 123, 0.3), Optional.of(TASK), 13, true,
                Optional.of(DroneFaultCode.UNREACHABLE));
        List<ModelPoint> route = new ArrayList<>();
        for (int i = 0; i < DroneNavigationView.MAX_POINTS; i++) {
            route.add(new ModelPoint(-28_000_010 + i, 64 + i % 2, 28_000_000));
        }
        var navigation = new DroneNavigationView(DroneNavigationStatus.WAITING_AIRSPACE,
                27, 3, 1_234, 4_321, Optional.of(new ModelPoint(-28_000_000.25, 65, 28_000_000)), route);
        var u = new DroneConsoleReport.Unit(d, -6, false, STOCK, List.of(), 14, 444,
                Optional.of(DroneFaultCode.NO_POWER), navigation);
        var t = new DroneConsoleReport.Task(TASK, RepairKind.HULL_SEAL, RepairPriorityTier.HULL_BREACH_ATMOSPHERE,
                ComponentGrade.CAPITAL, 22, STOCK, true);
        return new DroneConsoleReport(SHIP, true, DroneBehavior.DEFAULT, 6, 3200, STOCK,
                List.of(new DroneConsoleReport.Bay(new DroneBayId(3), ComponentGrade.CAPITAL, Optional.empty(),
                        0, false, Optional.empty())), List.of(u), List.of(t), 50, STOCK);
    }

    @Test
    void lateObserverReceivesCompleteCurrentSnapshot() {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            DroneConsoleWire.write(buf, report());
            assertEquals(report(), DroneConsoleWire.read(buf));
            assertEquals(0, buf.readableBytes());
        } finally {
            buf.release();
        }
    }

    @Test
    void refusesOversizedUnitListBeforeAllocatingRows() {
        var r = report();
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var rows = new ArrayList<DroneConsoleReport.Unit>();
            for (int i = 0; i <= DroneFleetSnapshot.MAX_BAYS; i++) {
                rows.add(r.units().get(0));
            }
            DroneConsoleWire.write(buf, new DroneConsoleReport(SHIP, false, r.behavior(), 6, 128, STOCK, r.bays(), rows,
                    List.of(), 0, STOCK));
            assertThrows(IllegalArgumentException.class, () -> DroneConsoleWire.read(buf));
        } finally {
            buf.release();
        }
    }

    @Test
    void refusesOldWireVersionAndInvalidRouteCountsBeforeReadingPoints() throws ReflectiveOperationException {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeVarInt(1);
            assertThrows(IllegalArgumentException.class, () -> DroneConsoleWire.read(buf));
            var readNavigation = DroneConsoleWire.class.getDeclaredMethod("readNavigation", FriendlyByteBuf.class);
            readNavigation.setAccessible(true);
            for (int count : new int[] {-1, DroneNavigationView.MAX_POINTS + 1}) {
                buf.clear();
                buf.writeEnum(DroneNavigationStatus.REPLANNING);
                buf.writeVarInt(27).writeVarInt(3).writeVarLong(1_234).writeVarInt(4_321);
                buf.writeBoolean(false);
                buf.writeVarInt(count);
                var failure = assertThrows(InvocationTargetException.class, () -> readNavigation.invoke(null, buf));
                assertTrue(failure.getCause() instanceof IllegalArgumentException);
                assertEquals(0, buf.readableBytes(), "count is rejected without consuming any point payload");
            }
        } finally {
            buf.release();
        }
    }

    @Test
    void commandsCarryExactTaskIdentityAndOnlyTargetSlotsOnThisShip() {
        assertEquals(new DroneCommand.AssignTask(DRONE, TASK),
                DroneConsoleAction.ASSIGN.order(report(), DRONE.slot(), TASK.value()).orElseThrow());
        assertTrue(DroneConsoleAction.ASSIGN.order(report(), 1, TASK.value()).isEmpty());
        var r = report();
        var empty = new DroneConsoleReport(SHIP, false, r.behavior(), 1, 128, STOCK, r.bays(), List.of(),
                List.of(), 0, List.of());
        assertEquals(new DroneCommand.Fabricate(new DroneBayId(3), ComponentGrade.LIGHT),
                DroneConsoleAction.FABRICATE.order(empty, ComponentGrade.LIGHT.wireCode(), 3).orElseThrow());
        assertTrue(DroneConsoleAction.FABRICATE.order(empty, 0, 2).isEmpty());
        assertTrue(DroneConsoleAction.RESERVE.order(report(), 2, -20).isEmpty());
        assertTrue(DroneConsoleAction.BACKLOG.order(report(), 2, Long.MAX_VALUE).isEmpty());
    }
}

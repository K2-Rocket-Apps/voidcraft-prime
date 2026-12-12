package dev.voidcraft.adapter.fabric.drone;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBehavior;
import dev.voidcraft.model.drone.DroneConsoleReport;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneNavigationStatus;
import dev.voidcraft.model.drone.DroneNavigationView;
import dev.voidcraft.model.drone.DronePolicy;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.drone.RepairPriorityTier;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;

/** The seat projection carries at most eight units, thirty-two open work orders and bounded material bills. */
public final class DroneConsoleWire {
    private static final int VERSION = 2;

    private DroneConsoleWire() {}

    public static void write(FriendlyByteBuf buf, DroneConsoleReport report) {
        buf.writeVarInt(VERSION);
        buf.writeVarLong(report.ship().value());
        buf.writeBoolean(report.locked());
        DroneBehavior b = report.behavior();
        buf.writeBoolean(b.auto());
        buf.writeEnum(b.policy());
        buf.writeByte(b.tierMask()).writeByte(b.launchWeight()).writeByte(b.backlog()).writeByte(b.reservePercent());
        buf.writeByte(report.capacity());
        buf.writeVarInt(report.lockerCapacity());
        writeStock(buf, report.locker());
        buf.writeVarInt(report.bays().size());
        for (var bay : report.bays()) {
            buf.writeVarLong(bay.id().value());
            buf.writeByte(bay.largest().wireCode());
            buf.writeOptional(bay.fabrication(), (out, grade) -> out.writeByte(grade.wireCode()));
            buf.writeVarInt(bay.elapsedTicks());
            buf.writeBoolean(bay.powered());
            buf.writeOptional(bay.fault(), FriendlyByteBuf::writeEnum);
        }
        buf.writeVarInt(report.units().size());
        for (var row : report.units()) {
            DroneView d = row.drone();
            buf.writeVarLong(d.id().value());
            buf.writeVarLong(d.bay().value());
            buf.writeUtf(d.designation(), 32);
            buf.writeByte(d.grade().wireCode());
            buf.writeEnum(d.state());
            buf.writeVarInt(d.health());
            buf.writeByte(d.batteryPercent());
            buf.writeVarInt(d.held());
            buf.writeDouble(d.pose().x()).writeDouble(d.pose().y()).writeDouble(d.pose().z());
            buf.writeVarLong(d.task().map(RepairTaskId::value).orElse(0L));
            buf.writeVarInt(d.progressTicks());
            buf.writeBoolean(d.paused());
            buf.writeOptional(d.fault(), FriendlyByteBuf::writeEnum);
            buf.writeVarInt(row.returnMarginSeconds());
            buf.writeBoolean(row.powered());
            writeStock(buf, row.cargo());
            writeStock(buf, row.reserved());
            buf.writeVarInt(row.maintenanceTicks());
            buf.writeVarInt(row.maintenanceTotal());
            buf.writeOptional(row.fault(), FriendlyByteBuf::writeEnum);
            writeNavigation(buf, row.navigation());
        }
        writeStock(buf, report.observedCargo());
        buf.writeVarInt(report.totalTasks());
        buf.writeVarInt(report.tasks().size());
        for (var task : report.tasks()) {
            buf.writeVarLong(task.id().value());
            buf.writeEnum(task.kind());
            buf.writeEnum(task.tier());
            buf.writeByte(task.grade().wireCode());
            buf.writeVarInt(task.ticks());
            writeStock(buf, task.materials());
            buf.writeBoolean(task.assigned());
        }
    }

    public static DroneConsoleReport read(FriendlyByteBuf buf) {
        if (buf.readVarInt() != VERSION) {
            throw new IllegalArgumentException("Unsupported drone console report version");
        }
        ShipKey ship = new ShipKey(buf.readVarLong());
        boolean locked = buf.readBoolean();
        DroneBehavior behavior = new DroneBehavior(buf.readBoolean(), buf.readEnum(DronePolicy.class),
                buf.readUnsignedByte(), buf.readUnsignedByte(), buf.readUnsignedByte(), buf.readUnsignedByte());
        int capacity = buf.readUnsignedByte();
        int lockerCapacity = buf.readVarInt();
        List<RepairMaterial> locker = readStock(buf);
        List<DroneConsoleReport.Bay> bays = list(buf, DroneFleetSnapshot.MAX_BAYS, () -> new DroneConsoleReport.Bay(
                new DroneBayId(buf.readVarLong()), readGrade(buf),
                buf.readOptional(DroneConsoleWire::readGrade), buf.readVarInt(), buf.readBoolean(),
                buf.readOptional(b -> b.readEnum(DroneFaultCode.class))));
        List<DroneConsoleReport.Unit> units = list(buf, DroneFleetSnapshot.MAX_BAYS, () -> readUnit(buf));
        var cargo = readStock(buf);
        int total = buf.readVarInt();
        List<DroneConsoleReport.Task> tasks = list(buf, DroneConsoleReport.MAX_TASKS, () -> new DroneConsoleReport.Task(
                new RepairTaskId(buf.readVarLong()), buf.readEnum(RepairKind.class),
                buf.readEnum(RepairPriorityTier.class), readGrade(buf), buf.readVarInt(),
                readStock(buf), buf.readBoolean()));
        return new DroneConsoleReport(ship, locked, behavior, capacity, lockerCapacity, locker, bays, units, tasks,
                total, cargo);
    }

    private static ComponentGrade readGrade(FriendlyByteBuf buf) {
        return ComponentGrade.fromWireCode(buf.readUnsignedByte()).orElseThrow();
    }

    private static DroneConsoleReport.Unit readUnit(FriendlyByteBuf buf) {
        DroneId id = new DroneId(buf.readVarLong());
        DroneBayId bay = new DroneBayId(buf.readVarLong());
        String designation = buf.readUtf(32);
        ComponentGrade grade = readGrade(buf);
        DroneState state = buf.readEnum(DroneState.class);
        int health = buf.readVarInt();
        int charge = buf.readUnsignedByte();
        int held = buf.readVarInt();
        ModelPoint pose = new ModelPoint(buf.readDouble(), buf.readDouble(), buf.readDouble());
        long task = buf.readVarLong();
        DroneView drone = new DroneView(id, bay, designation, grade, state, health, charge, held, pose,
                task == 0 ? Optional.empty() : Optional.of(new RepairTaskId(task)), buf.readVarInt(),
                buf.readBoolean(), buf.readOptional(b -> b.readEnum(DroneFaultCode.class)));
        return new DroneConsoleReport.Unit(drone, buf.readVarInt(), buf.readBoolean(), readStock(buf), readStock(buf),
                buf.readVarInt(), buf.readVarInt(), buf.readOptional(b -> b.readEnum(DroneFaultCode.class)),
                readNavigation(buf));
    }

    private static void writeNavigation(FriendlyByteBuf buf, DroneNavigationView view) {
        buf.writeEnum(view.status());
        buf.writeVarInt(view.waitingTicks());
        buf.writeVarInt(view.replans());
        buf.writeVarLong(view.returnTicks());
        buf.writeVarInt(view.expandedNodes());
        buf.writeOptional(view.obstruction(), DroneConsoleWire::writePoint);
        buf.writeVarInt(view.route().size());
        view.route().forEach(point -> writePoint(buf, point));
    }

    private static DroneNavigationView readNavigation(FriendlyByteBuf buf) {
        return new DroneNavigationView(buf.readEnum(DroneNavigationStatus.class), buf.readVarInt(), buf.readVarInt(),
                buf.readVarLong(), buf.readVarInt(), buf.readOptional(DroneConsoleWire::readPoint),
                list(buf, DroneNavigationView.MAX_POINTS, () -> readPoint(buf)));
    }

    private static void writePoint(FriendlyByteBuf buf, ModelPoint point) {
        buf.writeDouble(point.x()).writeDouble(point.y()).writeDouble(point.z());
    }

    private static ModelPoint readPoint(FriendlyByteBuf buf) {
        return new ModelPoint(buf.readDouble(), buf.readDouble(), buf.readDouble());
    }

    private static void writeStock(FriendlyByteBuf buf, List<RepairMaterial> stock) {
        buf.writeVarInt(stock.size());
        for (RepairMaterial item : stock) {
            buf.writeUtf(item.type().namespace(), 256);
            buf.writeUtf(item.type().path(), 256);
            buf.writeVarInt(item.count());
        }
    }

    private static List<RepairMaterial> readStock(FriendlyByteBuf buf) {
        return list(buf, 256, () -> new RepairMaterial(new BlockTypeId(buf.readUtf(256), buf.readUtf(256)),
                buf.readVarInt()));
    }

    private static <T> List<T> list(FriendlyByteBuf buf, int maximum, Supplier<T> read) {
        int size = buf.readVarInt();
        if (size < 0 || size > maximum) {
            throw new IllegalArgumentException("Drone console collection exceeds bound");
        }
        List<T> rows = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            rows.add(read.get());
        }
        return rows;
    }
}

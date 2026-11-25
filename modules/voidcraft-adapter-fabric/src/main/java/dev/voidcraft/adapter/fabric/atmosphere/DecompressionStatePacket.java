package dev.voidcraft.adapter.fabric.atmosphere;

import dev.voidcraft.contract.atmosphere.BulkheadProjection;
import dev.voidcraft.contract.atmosphere.DamageControlTaskProjection;
import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.atmosphere.DecompressionSourceProjection;
import dev.voidcraft.contract.atmosphere.DecompressionWireBudget;
import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.atmosphere.DecompressionDegradeReason;
import dev.voidcraft.model.atmosphere.DoorControlMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/** Bounded wire form of one role-scoped decompression topology-summary update or removal. */
public final class DecompressionStatePacket {

    public static final ResourceLocation CHANNEL =
            new ResourceLocation("voidcraft", "decompression_state");

    /** Below ADR-0003's smallest 16 KiB hard per-observer tick ceiling. */
    public static final int MAX_ENCODED_BYTES = DecompressionWireBudget.MAX_ENCODED_BYTES;

    private DecompressionStatePacket() {
    }

    /** Encode one complete change-only projection. */
    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        int start = buf.writerIndex();
        buf.writeLong(payload.shipId());
        buf.writeBoolean(payload.projection().isPresent());
        if (payload.projection().isEmpty()) {
            return;
        }
        DecompressionShipProjection projection = payload.projection().orElseThrow();
        requireBounded(projection);
        buf.writeLong(projection.stateVersion());
        buf.writeLong(projection.topologyVersion());
        buf.writeBoolean(projection.degraded());
        buf.writeByte(projection.degraded()
                ? ordinal(DecompressionDegradeReason.class, projection.degradeReason())
                : 0);
        buf.writeByte(projection.sources().size());
        for (DecompressionSourceProjection source : projection.sources()) {
            buf.writeLong(source.connectionId());
            buf.writeByte(ordinal(ConnectionKind.class, source.kind()));
            writeCell(buf, source.cellX(), source.cellY(), source.cellZ());
            buf.writeBoolean(source.vacuum());
            buf.writeInt(source.areaCells());
            buf.writeDouble(source.pressureGradientPascals());
            buf.writeFloat((float) source.severity());
        }
        buf.writeByte(projection.bulkheads().size());
        for (BulkheadProjection bulkhead : projection.bulkheads()) {
            buf.writeLong(bulkhead.componentId());
            writeCell(buf, bulkhead.cellX(), bulkhead.cellY(), bulkhead.cellZ());
            buf.writeByte(ordinal(DoorControlMode.class, bulkhead.controlMode()));
            buf.writeBoolean(bulkhead.open());
            buf.writeByte(ordinal(BulkheadOutcome.class, bulkhead.outcome()));
            buf.writeInt(bulkhead.demandWatts());
            buf.writeInt(bulkhead.servedWatts());
        }
        buf.writeByte(projection.tasks().size());
        for (DamageControlTaskProjection task : projection.tasks()) {
            buf.writeByte(ordinal(DamageControlTaskKind.class, task.kind()));
            writeCell(buf, task.cellX(), task.cellY(), task.cellZ());
            buf.writeFloat((float) task.severity());
            buf.writeUtf(task.causeRef(), 32);
            writeStrings(buf, task.affectedSystems());
            writeStrings(buf, task.prerequisites());
            writeStrings(buf, task.equipment());
            buf.writeUtf(task.accessibility(), 32);
            buf.writeUtf(task.recommendedAction(), 32);
        }
        buf.writeInt(projection.affectedEntityCount());
        buf.writeInt(projection.omittedSourceCount());
        buf.writeInt(projection.omittedBulkheadCount());
        buf.writeInt(projection.omittedTaskCount());
        buf.writeBoolean(projection.workBudgetExhausted());
        if (buf.writerIndex() - start > MAX_ENCODED_BYTES) {
            throw new IllegalArgumentException("decompression packet exceeds byte budget");
        }
    }

    /** Decode and revalidate the same projection contract the server projected. */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        if (buf.readableBytes() > MAX_ENCODED_BYTES) {
            throw new IllegalArgumentException("decompression packet exceeds byte budget");
        }
        long shipId = buf.readLong();
        if (!buf.readBoolean()) {
            return Payload.clear(shipId);
        }
        long stateVersion = buf.readLong();
        long topologyVersion = buf.readLong();
        boolean degraded = buf.readBoolean();
        int reasonOrdinal = buf.readUnsignedByte();
        String reason = degraded
                ? value(DecompressionDegradeReason.values(), reasonOrdinal).name()
                : "";
        int sourceCount = boundedCount(buf, DecompressionShipProjection.MAX_SOURCES);
        List<DecompressionSourceProjection> sources = new ArrayList<>(sourceCount);
        for (int index = 0; index < sourceCount; index++) {
            long connection = buf.readLong();
            String kind = value(ConnectionKind.values(), buf.readUnsignedByte()).name();
            int x = buf.readInt();
            int y = buf.readInt();
            int z = buf.readInt();
            boolean vacuum = buf.readBoolean();
            int area = buf.readInt();
            double pressure = buf.readDouble();
            double severity = buf.readFloat();
            sources.add(new DecompressionSourceProjection(
                    connection, kind, x, y, z, vacuum, area, pressure, severity));
        }
        int bulkheadCount = boundedCount(buf, DecompressionShipProjection.MAX_BULKHEADS);
        List<BulkheadProjection> bulkheads = new ArrayList<>(bulkheadCount);
        for (int index = 0; index < bulkheadCount; index++) {
            long component = buf.readLong();
            int x = buf.readInt();
            int y = buf.readInt();
            int z = buf.readInt();
            String mode = value(DoorControlMode.values(), buf.readUnsignedByte()).name();
            boolean open = buf.readBoolean();
            String outcome = value(BulkheadOutcome.values(), buf.readUnsignedByte()).name();
            bulkheads.add(new BulkheadProjection(
                    component, x, y, z, mode, open, outcome, buf.readInt(), buf.readInt()));
        }
        int taskCount = boundedCount(buf, DecompressionShipProjection.MAX_TASKS);
        List<DamageControlTaskProjection> tasks = new ArrayList<>(taskCount);
        for (int index = 0; index < taskCount; index++) {
            String kind = value(DamageControlTaskKind.values(), buf.readUnsignedByte()).name();
            tasks.add(new DamageControlTaskProjection(
                    kind,
                    buf.readInt(),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readFloat(),
                    buf.readUtf(32),
                    readStrings(buf),
                    readStrings(buf),
                    readStrings(buf),
                    buf.readUtf(32),
                    buf.readUtf(32)));
        }
        DecompressionShipProjection projection = new DecompressionShipProjection(
                true,
                stateVersion,
                topologyVersion,
                degraded,
                reason,
                sources,
                bulkheads,
                tasks,
                buf.readInt(),
                buf.readInt(),
                buf.readInt(),
                buf.readInt(),
                buf.readBoolean());
        return Payload.state(shipId, projection);
    }

    private static void writeStrings(FriendlyByteBuf buf, List<String> values) {
        if (values.size() > 1) {
            throw new IllegalArgumentException("task context list exceeds its wire bound");
        }
        buf.writeByte(values.size());
        for (String value : values) {
            buf.writeUtf(value, 32);
        }
    }

    private static List<String> readStrings(FriendlyByteBuf buf) {
        int count = boundedCount(buf, 1);
        List<String> values = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            values.add(buf.readUtf(32));
        }
        return List.copyOf(values);
    }

    private static void requireBounded(DecompressionShipProjection projection) {
        if (!projection.available()
                || projection.sources().size() > DecompressionShipProjection.MAX_SOURCES
                || projection.bulkheads().size() > DecompressionShipProjection.MAX_BULKHEADS
                || projection.tasks().size() > DecompressionShipProjection.MAX_TASKS) {
            throw new IllegalArgumentException("only bounded available projections go on the wire");
        }
    }

    private static int boundedCount(FriendlyByteBuf buf, int maximum) {
        int count = buf.readUnsignedByte();
        if (count > maximum) {
            throw new IllegalArgumentException("decompression row count exceeds contract");
        }
        return count;
    }

    private static void writeCell(FriendlyByteBuf buf, int x, int y, int z) {
        buf.writeInt(x);
        buf.writeInt(y);
        buf.writeInt(z);
    }

    private static <E extends Enum<E>> int ordinal(Class<E> type, String name) {
        return Enum.valueOf(type, name).ordinal();
    }

    private static <E> E value(E[] values, int ordinal) {
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("unknown decompression enum ordinal " + ordinal);
        }
        return values[ordinal];
    }

    /** VS rendering id plus an available state, or empty to erase a revoked/retired ship. */
    public record Payload(long shipId, Optional<DecompressionShipProjection> projection) {

        public Payload {
            Objects.requireNonNull(projection, "projection");
            projection.ifPresent(DecompressionStatePacket::requireBounded);
            projection = projection.map(DecompressionWireBudget::fit);
        }

        public static Payload state(long shipId, DecompressionShipProjection projection) {
            return new Payload(shipId, Optional.of(projection));
        }

        public static Payload clear(long shipId) {
            return new Payload(shipId, Optional.empty());
        }
    }
}

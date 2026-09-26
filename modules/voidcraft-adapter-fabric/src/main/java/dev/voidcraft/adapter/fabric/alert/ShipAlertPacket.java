package dev.voidcraft.adapter.fabric.alert;

import dev.voidcraft.contract.alert.ShipAlertEntry;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * Bounded wire form of one observer's Issue #161 alert projection, or its removal.
 *
 * <p>The shape is {@code BridgeReadoutPacket}'s: a ship id, a present flag that doubles as the
 * entitlement-removal form, a monotonic version, then rows whose count is re-checked against the
 * contract on the way in. Every alert is a kind ordinal, never text: the client translates the
 * kind, so no server can put a sentence on this channel. Nothing here decides what an observer may
 * see — the projector already routed and redacted every entry.
 *
 * <p>{@link #MAX_ENCODED_BYTES} follows from the contract's caps: eight entries of at most
 * twenty-six bytes each (two enum bytes, a subject tag and at most twelve bytes of cell, a
 * five-byte count, a held flag and a five-byte lifetime) plus a header of at most twenty-seven bytes
 * is 235 bytes, so 512 is a ceiling with margin rather than a hope, and {@link #write} refuses
 * anything past it.
 */
public final class ShipAlertPacket {

    /** The play channel alerts travel on. */
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "ship_alerts");

    /** A hard per-delivery ceiling, far below ADR-0003's 16 KiB per-observer tick ceiling. */
    public static final int MAX_ENCODED_BYTES = 512;

    /**
     * What Minecraft's own framing adds to every packet on this channel, in bytes: a three-byte
     * frame length, the compression header, the packet id, and {@code voidcraft:ship_alerts} as a
     * length-prefixed string (1 + 21). Counted by the bandwidth measurement because a per-observer
     * budget is spent on what the connection carries, not on what {@link #write} produces.
     */
    public static final int WIRE_OVERHEAD_BYTES = 3 + 1 + 1 + 1 + 21;

    private static final int NO_SUBJECT = 0;

    private ShipAlertPacket() {
    }

    /**
     * Encodes one projection, or one removal.
     *
     * @param buf the buffer
     * @param payload what to encode
     */
    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        int start = buf.writerIndex();
        buf.writeLong(payload.shipId());
        buf.writeBoolean(payload.projection().isPresent());
        if (payload.projection().isEmpty()) {
            return;
        }
        ShipAlertProjection projection = payload.projection().orElseThrow();
        buf.writeVarLong(projection.stateVersion());
        buf.writeByte(projection.scope().ordinal());
        buf.writeByte(projection.shipLevel().ordinal());
        buf.writeVarInt(projection.rolledUp());
        buf.writeByte(projection.entries().size());
        for (ShipAlertEntry entry : projection.entries()) {
            buf.writeByte(entry.kind().ordinal());
            buf.writeByte(entry.level().ordinal());
            writeSubject(buf, entry.subject());
            buf.writeVarInt(entry.count());
            buf.writeBoolean(entry.held());
            buf.writeVarInt(entry.remainingTicks());
        }
        if (buf.writerIndex() - start > MAX_ENCODED_BYTES) {
            throw new IllegalArgumentException("ship alert packet exceeds byte budget");
        }
    }

    /**
     * Decodes and revalidates the same contract the server projected.
     *
     * @param buf the buffer
     * @return the payload
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        if (buf.readableBytes() > MAX_ENCODED_BYTES) {
            throw new IllegalArgumentException("ship alert packet exceeds byte budget");
        }
        long shipId = buf.readLong();
        if (!buf.readBoolean()) {
            return Payload.clear(shipId);
        }
        long version = buf.readVarLong();
        ShipAlertProjection.Scope scope = value(ShipAlertProjection.Scope.values(), buf.readUnsignedByte());
        AlertLevel shipLevel = value(AlertLevel.values(), buf.readUnsignedByte());
        int rolledUp = buf.readVarInt();
        int count = buf.readUnsignedByte();
        if (count > ShipAlertProjection.MAX_ENTRIES) {
            throw new IllegalArgumentException("ship alert entry count exceeds contract");
        }
        List<ShipAlertEntry> entries = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            ShipAlertKind kind = value(ShipAlertKind.values(), buf.readUnsignedByte());
            AlertLevel level = value(AlertLevel.values(), buf.readUnsignedByte());
            Optional<ShipAlertSubject> subject = readSubject(buf);
            entries.add(new ShipAlertEntry(
                    kind, level, subject, buf.readVarInt(), buf.readBoolean(), buf.readVarInt()));
        }
        return Payload.projection(
                shipId, new ShipAlertProjection(true, version, scope, shipLevel, entries, rolledUp));
    }

    /**
     * The encoded body size of one payload, measured by encoding it.
     *
     * @param payload the payload
     * @return bytes {@link #write} produces for it, excluding {@link #WIRE_OVERHEAD_BYTES}
     */
    public static int encodedBytes(Payload payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            write(buf, payload);
            return buf.readableBytes();
        } finally {
            buf.release();
        }
    }

    /**
     * Encodes a payload and decodes it again through this codec, for measurements and conformance
     * checks that must see exactly what a client would decode, without a connection.
     *
     * @param payload the payload
     * @return what a client decodes from it
     */
    public static Payload roundTrip(Payload payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            write(buf, payload);
            return read(buf);
        } finally {
            buf.release();
        }
    }

    private static void writeSubject(FriendlyByteBuf buf, Optional<ShipAlertSubject> subject) {
        if (subject.isEmpty()) {
            buf.writeByte(NO_SUBJECT);
            return;
        }
        ShipAlertSubject named = subject.get();
        buf.writeByte(named.type().ordinal());
        if (named.cell().isPresent()) {
            BlockCell cell = named.cell().get();
            buf.writeInt(cell.x());
            buf.writeInt(cell.y());
            buf.writeInt(cell.z());
        } else {
            buf.writeVarLong(named.id());
        }
    }

    private static Optional<ShipAlertSubject> readSubject(FriendlyByteBuf buf) {
        ShipAlertKind.SubjectType type = value(ShipAlertKind.SubjectType.values(), buf.readUnsignedByte());
        if (type == ShipAlertKind.SubjectType.NONE) {
            return Optional.empty();
        }
        if (type == ShipAlertKind.SubjectType.CELL) {
            return Optional.of(ShipAlertSubject.cell(new BlockCell(buf.readInt(), buf.readInt(), buf.readInt())));
        }
        return Optional.of(new ShipAlertSubject(type, buf.readVarLong(), Optional.empty()));
    }

    private static <E> E value(E[] values, int ordinal) {
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("unknown ship alert enum ordinal " + ordinal);
        }
        return values[ordinal];
    }

    /**
     * The id the client holds for the ship, plus a projection, or empty to erase one.
     *
     * @param shipId the id the receiving client holds for the ship
     * @param projection the projection, empty when the observer's entitlement was withdrawn
     */
    public record Payload(long shipId, Optional<ShipAlertProjection> projection) {

        public Payload {
            Objects.requireNonNull(projection, "projection");
            projection.ifPresent(value -> {
                if (!value.available()) {
                    throw new IllegalArgumentException("only available projections go on the wire");
                }
            });
        }

        public static Payload projection(long shipId, ShipAlertProjection projection) {
            return new Payload(shipId, Optional.of(projection));
        }

        public static Payload clear(long shipId) {
            return new Payload(shipId, Optional.empty());
        }
    }
}

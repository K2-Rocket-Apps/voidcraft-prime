package dev.voidcraft.adapter.fabric.power;

import dev.voidcraft.contract.power.PowerPanelReport;
import dev.voidcraft.model.power.BreakerMover;
import dev.voidcraft.model.power.EmergencyPowerMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;

/**
 * {@code voidcraft:power_panel_view} version 2 (version 1 had no reserve): one Engineering console's power report,
 * at most {@link #MAX_BYTES}. The reader refuses anything it does not understand whole.
 */
public final class PowerPanelCodec {
    /** The wire version. */
    public static final int VERSION = 2;
    /** The largest report sent or read. */
    public static final int MAX_BYTES = 4_096;

    private static final int CLOSED = 1;
    private static final int DAMAGED = 2;
    private static final int AUTO_MAY_USE = 4;
    private static final int TIE = 8;
    private static final int LOCK_ON = 1;
    private static final int LOCK_OFF_ORDERED = 2;
    private static final int LOCK_RECOVERING = 4;

    /**
     * A report and the menu it belongs to.
     *
     * @param menu the container id
     * @param report the report
     */
    public record Decoded(int menu, PowerPanelReport report) {}

    private PowerPanelCodec() {}

    /**
     * @param buf where to write
     * @param menu the container id the report belongs to
     * @param report the report
     * @throws IllegalArgumentException when it would be over {@link #MAX_BYTES}
     */
    public static void write(FriendlyByteBuf buf, int menu, PowerPanelReport report) {
        Objects.requireNonNull(report, "report");
        if (menu < 0) {
            throw new IllegalArgumentException("menu id must not be negative");
        }
        int start = buf.writerIndex();
        buf.writeByte(VERSION);
        buf.writeVarInt(menu);
        buf.writeLong(report.ship().value());
        buf.writeByte(report.autoMode().ordinal());
        buf.writeByte(report.breakers().size());
        buf.writeVarInt(report.breakersOmitted());
        for (PowerPanelReport.Breaker breaker : report.breakers()) {
            buf.writeByte(breaker.number());
            buf.writeVarInt(zigzag(breaker.cell().x()));
            buf.writeVarInt(zigzag(breaker.cell().y()));
            buf.writeVarInt(zigzag(breaker.cell().z()));
            byte[] label = breaker.label().getBytes(StandardCharsets.UTF_8);
            buf.writeByte(label.length);
            buf.writeBytes(label);
            buf.writeByte((breaker.closed() ? CLOSED : 0) | (breaker.damaged() ? DAMAGED : 0)
                    | (breaker.autoMayUse() ? AUTO_MAY_USE : 0) | (breaker.tie() ? TIE : 0));
            buf.writeByte(breaker.lastBy().ordinal());
        }
        buf.writeVarLong(report.stored());
        buf.writeVarLong(report.capacity());
        buf.writeVarLong(report.reserve());
        buf.writeVarInt(report.chargeWatts());
        buf.writeVarInt(report.dischargeWatts());
        PowerPanelReport.Lock lock = report.lock();
        buf.writeByte((lock.on() ? LOCK_ON : 0) | (lock.offOrdered() ? LOCK_OFF_ORDERED : 0)
                | (lock.recovering() ? LOCK_RECOVERING : 0));
        buf.writeVarInt(lock.secondsLeft());
        buf.writeByte(lock.lockedNetworks());
        buf.writeByte(lock.cause().ordinal());
        if (buf.writerIndex() - start > MAX_BYTES) {
            buf.writerIndex(start);
            throw new IllegalArgumentException("a power panel report over " + MAX_BYTES + " bytes");
        }
    }

    /**
     * @param buf the whole packet
     * @return the report, empty when the packet is malformed, too long, short, or of another version
     */
    public static Optional<Decoded> read(FriendlyByteBuf buf) {
        if (buf.readableBytes() > MAX_BYTES) {
            return Optional.empty();
        }
        try {
            if (buf.readUnsignedByte() != VERSION) {
                return Optional.empty();
            }
            int menu = buf.readVarInt();
            ShipKey ship = new ShipKey(buf.readLong());
            EmergencyPowerMode mode = enumOf(EmergencyPowerMode.values(), buf.readUnsignedByte());
            int count = buf.readUnsignedByte();
            if (menu < 0 || mode == null || count > PowerPanelReport.MAX_BREAKERS) {
                return Optional.empty();
            }
            int omitted = buf.readVarInt();
            List<PowerPanelReport.Breaker> breakers = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                int number = buf.readUnsignedByte();
                BlockCell cell = new BlockCell(unzigzag(buf.readVarInt()), unzigzag(buf.readVarInt()),
                        unzigzag(buf.readVarInt()));
                int length = buf.readUnsignedByte();
                if (length > PowerPanelReport.MAX_LABEL_BYTES || length > buf.readableBytes()) {
                    return Optional.empty();
                }
                byte[] label = new byte[length];
                buf.readBytes(label);
                int flags = buf.readUnsignedByte();
                BreakerMover by = enumOf(BreakerMover.values(), buf.readUnsignedByte());
                if (by == null || (flags & ~(CLOSED | DAMAGED | AUTO_MAY_USE | TIE)) != 0) {
                    return Optional.empty();
                }
                breakers.add(new PowerPanelReport.Breaker(number, cell, new String(label, StandardCharsets.UTF_8),
                        (flags & CLOSED) != 0, (flags & DAMAGED) != 0, (flags & AUTO_MAY_USE) != 0,
                        (flags & TIE) != 0, by));
            }
            long stored = buf.readVarLong();
            long capacity = buf.readVarLong();
            long reserve = buf.readVarLong();
            int charge = buf.readVarInt();
            int discharge = buf.readVarInt();
            int lockFlags = buf.readUnsignedByte();
            int seconds = buf.readVarInt();
            int networks = buf.readUnsignedByte();
            PowerPanelReport.LockCause cause = enumOf(PowerPanelReport.LockCause.values(), buf.readUnsignedByte());
            if (cause == null || buf.readableBytes() != 0
                    || (lockFlags & ~(LOCK_ON | LOCK_OFF_ORDERED | LOCK_RECOVERING)) != 0) {
                return Optional.empty();
            }
            var lock = new PowerPanelReport.Lock((lockFlags & LOCK_ON) != 0, (lockFlags & LOCK_OFF_ORDERED) != 0,
                    (lockFlags & LOCK_RECOVERING) != 0, seconds, networks, cause);
            return Optional.of(new Decoded(menu, new PowerPanelReport(ship, mode, breakers, omitted, stored,
                    capacity, reserve, charge, discharge, lock)));
        } catch (RuntimeException malformed) {
            // A truncated varint, a short read or a record that refuses its values: not a report.
            return Optional.empty();
        }
    }

    private static <E extends Enum<E>> E enumOf(E[] values, int ordinal) {
        return ordinal < values.length ? values[ordinal] : null;
    }

    private static int zigzag(int value) {
        return (value << 1) ^ (value >> 31);
    }

    private static int unzigzag(int value) {
        return (value >>> 1) ^ -(value & 1);
    }
}

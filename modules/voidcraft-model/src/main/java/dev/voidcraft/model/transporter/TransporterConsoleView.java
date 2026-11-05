package dev.voidcraft.model.transporter;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What a Transporter Operations console shows its seat (ADR-0152 Amendment 3), and its wire form on
 * {@code voidcraft:transporter_view}. Built by the server from its own state; the client draws it and decides nothing.
 * It names the installation's pads by cell, which the seat is entitled to: they are on the ship it sits aboard.
 *
 * @param bound whether a core is within binding reach of the console; nothing else is meaningful when not
 * @param core the installation's core key
 * @param grade the core's class
 * @param online whether the installation is IDLE (served and intact)
 * @param standby whether it stands by
 * @param stage the operation's stage, empty while nothing is chosen
 * @param sequenceTick ticks since ENERGIZE, or -1
 * @param capacitorPermille the capacitor's fill against what the chosen transport needs
 * @param heatPermille the core's heat against its capacity
 * @param alarm the heat's alarm level
 * @param cooldownTicks ticks until it may energize again
 * @param selfCountdownTicks ticks until a self-energize fires, or -1
 * @param lockPermille the lock's quality, 0 to 1000
 * @param source the chosen source pad's index in {@code pads}, or -1
 * @param destination the chosen destination pad's index in {@code pads}, or -1
 * @param pads the installation's pads, in key order
 * @param lastFault what was last refused, or cancelled an operation
 * @param transports passengers moved since boot
 * @param target the other ship chosen as the destination, 0 when it is this ship (then {@code destination} names the
 *     pad)
 * @param targetPad the chosen pad's index among the target ship's pads, or -1
 * @param targetPads how many pads the target ship has
 * @param distanceMetres the beam's length, whole metres
 */
public record TransporterConsoleView(boolean bound, long core, ComponentGrade grade, boolean online, boolean standby,
        Optional<TransportStage> stage, int sequenceTick, int capacitorPermille, int heatPermille,
        ThermalAlarmLevel alarm, int cooldownTicks, int selfCountdownTicks, int lockPermille, int source,
        int destination, List<Pad> pads, Optional<TransportFaultCode> lastFault, long transports, long target,
        int targetPad, int targetPads, int distanceMetres) {

    /** The wire version. */
    public static final int VERSION = 1;

    /** The most pads a view carries. */
    public static final int MAX_PADS = 16;

    /** The most bytes a view's wire form may take. */
    public static final int MAX_BYTES = 1_024;

    /** A console with no core in reach. */
    public static final TransporterConsoleView UNBOUND = new TransporterConsoleView(false, 0, ComponentGrade.STANDARD,
            false, false, Optional.empty(), -1, 0, 0, ThermalAlarmLevel.NOMINAL, 0, -1, 0, -1, -1, List.of(),
            Optional.empty(), 0, 0, -1, 0, 0);

    public TransporterConsoleView {
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(alarm, "alarm");
        pads = List.copyOf(pads);
        Objects.requireNonNull(lastFault, "lastFault");
        if (pads.size() > MAX_PADS) {
            throw new IllegalArgumentException("a view carries at most " + MAX_PADS + " pads, got " + pads.size());
        }
        if (source < -1 || source >= pads.size() || destination < -1 || destination >= pads.size()) {
            throw new IllegalArgumentException("pad indices out of range: " + source + ", " + destination);
        }
    }

    /**
     * One pad as the console lists it.
     *
     * @param key its component key
     * @param x its cell
     * @param y its cell
     * @param z its cell
     * @param inService whether it may be used
     * @param occupants how many players stand on it
     * @param emitter whether an emitter hangs over it
     */
    public record Pad(long key, int x, int y, int z, boolean inService, int occupants, boolean emitter) {
    }

    /**
     * @return the view's bytes
     */
    public byte[] encode() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeBoolean(bound);
            out.writeLong(core);
            out.writeByte(grade.ordinal());
            out.writeBoolean(online);
            out.writeBoolean(standby);
            out.writeByte(stage.map(Enum::ordinal).orElse(-1));
            out.writeInt(sequenceTick);
            out.writeShort(capacitorPermille);
            out.writeShort(heatPermille);
            out.writeByte(alarm.ordinal());
            out.writeInt(cooldownTicks);
            out.writeInt(selfCountdownTicks);
            out.writeShort(lockPermille);
            out.writeByte(source);
            out.writeByte(destination);
            out.writeByte(pads.size());
            for (Pad pad : pads) {
                out.writeLong(pad.key());
                out.writeInt(pad.x());
                out.writeInt(pad.y());
                out.writeInt(pad.z());
                out.writeBoolean(pad.inService());
                out.writeByte(Math.min(127, pad.occupants()));
                out.writeBoolean(pad.emitter());
            }
            out.writeShort(lastFault.map(Enum::ordinal).orElse(-1));
            out.writeLong(transports);
            out.writeLong(target);
            out.writeShort(targetPad);
            out.writeShort(targetPads);
            out.writeInt(distanceMetres);
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /**
     * @param bytes a view's bytes, from the server
     * @return the view
     * @throws IllegalArgumentException when the bytes are not a view this version reads
     */
    public static TransporterConsoleView decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("a transporter view is at most " + MAX_BYTES + " bytes");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version = in.readByte();
            if (version != VERSION) {
                throw new IllegalArgumentException("unknown transporter view version " + version);
            }
            boolean bound = in.readBoolean();
            long core = in.readLong();
            ComponentGrade grade = pick(ComponentGrade.values(), in.readByte());
            boolean online = in.readBoolean();
            boolean standby = in.readBoolean();
            int stageOrdinal = in.readByte();
            Optional<TransportStage> stage = stageOrdinal < 0 ? Optional.empty()
                    : Optional.of(pick(TransportStage.values(), stageOrdinal));
            int sequenceTick = in.readInt();
            int capacitor = in.readShort();
            int heat = in.readShort();
            ThermalAlarmLevel alarm = pick(ThermalAlarmLevel.values(), in.readByte());
            int cooldown = in.readInt();
            int countdown = in.readInt();
            int lock = in.readShort();
            int source = in.readByte();
            int destination = in.readByte();
            int count = in.readByte();
            if (count < 0 || count > MAX_PADS) {
                throw new IllegalArgumentException("pad count out of range: " + count);
            }
            List<Pad> pads = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                pads.add(new Pad(in.readLong(), in.readInt(), in.readInt(), in.readInt(), in.readBoolean(),
                        in.readByte(), in.readBoolean()));
            }
            int faultOrdinal = in.readShort();
            Optional<TransportFaultCode> fault = faultOrdinal < 0 ? Optional.empty()
                    : Optional.of(pick(TransportFaultCode.values(), faultOrdinal));
            long transports = in.readLong();
            long target = in.readLong();
            int targetPad = in.readShort();
            int targetPads = in.readShort();
            int distance = in.readInt();
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes after a transporter view");
            }
            return new TransporterConsoleView(bound, core, grade, online, standby, stage, sequenceTick, capacitor,
                    heat, alarm, cooldown, countdown, lock, source, destination, pads, fault, transports, target,
                    targetPad, targetPads, distance);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated transporter view", truncated);
        }
    }

    private static <T> T pick(T[] values, int ordinal) {
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("ordinal out of range: " + ordinal);
        }
        return values[ordinal];
    }
}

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
 * @param hologramShip the ship the console's hologram draws, by its client-facing id, 0 when none (Amendment 6)
 * @param rooms the room labels the markers name, at most {@link #MAX_ROOMS} (Amendment 7)
 * @param markers the landing markers on the hologram's ship, at most {@link #MAX_MARKERS} (Amendment 7)
 * @param selectedMarker the chosen marker's id, or -1
 */
public record TransporterConsoleView(boolean bound, long core, ComponentGrade grade, boolean online, boolean standby,
        Optional<TransportStage> stage, int sequenceTick, int capacitorPermille, int heatPermille,
        ThermalAlarmLevel alarm, int cooldownTicks, int selfCountdownTicks, int lockPermille, int source,
        int destination, List<Pad> pads, Optional<TransportFaultCode> lastFault, long transports, long target,
        int targetPad, int targetPads, int distanceMetres, long hologramShip, List<String> rooms,
        List<Marker> markers, int selectedMarker) {

    /** The wire version: 2 adds the hologram's ship, rooms and markers. */
    public static final int VERSION = 2;

    /** The most room labels a view carries. */
    public static final int MAX_ROOMS = 16;

    /** The most characters of a room label. */
    public static final int MAX_ROOM_CHARS = 32;

    /** The most markers a view carries (plan section 7.3: 64 on screen). */
    public static final int MAX_MARKERS = 64;

    /** The most pads a view carries. */
    public static final int MAX_PADS = 16;

    /** The most bytes a view's wire form may take. */
    public static final int MAX_BYTES = 4_096;

    /** A console with no core in reach. */
    public static final TransporterConsoleView UNBOUND = new TransporterConsoleView(false, 0, ComponentGrade.STANDARD,
            false, false, Optional.empty(), -1, 0, 0, ThermalAlarmLevel.NOMINAL, 0, -1, 0, -1, -1, List.of(),
            Optional.empty(), 0, 0, -1, 0, 0, 0, List.of(), List.of(), -1);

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
        rooms = List.copyOf(rooms);
        markers = List.copyOf(markers);
        if (rooms.size() > MAX_ROOMS || markers.size() > MAX_MARKERS) {
            throw new IllegalArgumentException("a view carries at most " + MAX_ROOMS + " rooms and " + MAX_MARKERS
                    + " markers");
        }
        for (String room : rooms) {
            if (room.length() > MAX_ROOM_CHARS) {
                throw new IllegalArgumentException("a room label is at most " + MAX_ROOM_CHARS + " characters");
            }
        }
        for (Marker marker : markers) {
            if (marker.room() < -1 || marker.room() >= rooms.size()) {
                throw new IllegalArgumentException("a marker names room " + marker.room() + " of " + rooms.size());
            }
        }
    }

    /**
     * One landing marker, where the hologram's ship holds it (plan section 7.2). The client sends back only its id.
     *
     * @param id the marker's id, as the server knows it
     * @param room its room label's index, or -1
     * @param x its slot's centre, in the hologram ship's model space
     * @param y the slot's floor
     * @param z its slot's centre
     * @param colour its state
     * @param reasons why it is not GREEN, as {@link LandingMarkerReason#bits}
     */
    public record Marker(int id, int room, float x, float y, float z, LandingMarkerColour colour, int reasons) {

        public Marker {
            Objects.requireNonNull(colour, "colour");
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
                throw new IllegalArgumentException("a marker's place must be finite");
            }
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
            out.writeLong(hologramShip);
            out.writeByte(rooms.size());
            for (String room : rooms) {
                out.writeUTF(room);
            }
            out.writeByte(markers.size());
            for (Marker marker : markers) {
                out.writeInt(marker.id());
                out.writeByte(marker.room());
                out.writeFloat(marker.x());
                out.writeFloat(marker.y());
                out.writeFloat(marker.z());
                out.writeByte(marker.colour().ordinal());
                out.writeInt(marker.reasons());
            }
            out.writeInt(selectedMarker);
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
            long hologramShip = in.readLong();
            int roomCount = in.readByte();
            if (roomCount < 0 || roomCount > MAX_ROOMS) {
                throw new IllegalArgumentException("room count out of range: " + roomCount);
            }
            List<String> rooms = new ArrayList<>();
            for (int i = 0; i < roomCount; i++) {
                rooms.add(in.readUTF());
            }
            int markerCount = in.readByte();
            if (markerCount < 0 || markerCount > MAX_MARKERS) {
                throw new IllegalArgumentException("marker count out of range: " + markerCount);
            }
            List<Marker> markers = new ArrayList<>();
            for (int i = 0; i < markerCount; i++) {
                markers.add(new Marker(in.readInt(), in.readByte(), in.readFloat(), in.readFloat(), in.readFloat(),
                        pick(LandingMarkerColour.values(), in.readByte()), in.readInt()));
            }
            int selectedMarker = in.readInt();
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes after a transporter view");
            }
            return new TransporterConsoleView(bound, core, grade, online, standby, stage, sequenceTick, capacitor,
                    heat, alarm, cooldown, countdown, lock, source, destination, pads, fault, transports, target,
                    targetPad, targetPads, distance, hologramShip, rooms, markers, selectedMarker);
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

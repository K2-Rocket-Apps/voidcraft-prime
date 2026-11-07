package dev.voidcraft.model.transporter;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.shield.ShieldRegion;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What a ship's bridge seats are told of her transporters (plan sections 12.3 and 13.5, ADR-0152 Amendment 16): the
 * transport windows open on her shield regions, the window requests waiting on her Tactical console and her policy,
 * and each installation's load for Engineering. Sent only to a seat of her own at Tactical, the Captain's console or
 * Engineering; it names no other ship.
 *
 * @param windows the open windows, at most {@link #MAX_WINDOWS}
 * @param requests the requests waiting on her Tactical console, at most {@link #MAX_REQUESTS}
 * @param autoApprove whether she opens a friendly request at once (D-07)
 * @param loads her installations, at most {@link #MAX_LOADS}
 */
public record TransporterShipStatus(List<Window> windows, List<Request> requests, boolean autoApprove,
        List<Load> loads) {

    /** The wire version. */
    public static final int VERSION = 1;
    /** One a region. */
    public static final int MAX_WINDOWS = ShieldRegion.values().length;
    /** The most requests a ship holds. */
    public static final int MAX_REQUESTS = 8;
    /** The most installations listed. */
    public static final int MAX_LOADS = 8;
    /** Nothing open, nothing asked, no transporter. */
    public static final TransporterShipStatus NONE = new TransporterShipStatus(List.of(), List.of(), false,
            List.of());

    public TransporterShipStatus {
        windows = List.copyOf(Objects.requireNonNull(windows, "windows"));
        requests = List.copyOf(Objects.requireNonNull(requests, "requests"));
        loads = List.copyOf(Objects.requireNonNull(loads, "loads"));
        if (windows.size() > MAX_WINDOWS || requests.size() > MAX_REQUESTS || loads.size() > MAX_LOADS) {
            throw new IllegalArgumentException("too many windows, requests or loads");
        }
    }

    /**
     * An open window.
     *
     * @param region the region stood down
     * @param ticksLeft until it closes
     * @param forTransport whether it was opened for a transport, and closes when that ends
     */
    public record Window(ShieldRegion region, int ticksLeft, boolean forTransport) {
        public Window {
            Objects.requireNonNull(region, "region");
            if (ticksLeft < 0) {
                throw new IllegalArgumentException("ticks left is not negative");
            }
        }
    }

    /**
     * A request waiting on her Tactical console.
     *
     * @param id its id, which APPROVE and DENY send back
     * @param region the region asked for
     * @param fromOwnShip whether her own transporter asked, else a friendly ship's
     * @param ticksLeft until it lapses
     */
    public record Request(long id, ShieldRegion region, boolean fromOwnShip, int ticksLeft) {
        public Request {
            Objects.requireNonNull(region, "region");
            if (id <= 0 || ticksLeft < 0) {
                throw new IllegalArgumentException("a request's id is positive and its ticks not negative");
            }
        }
    }

    /**
     * One installation's load, as Engineering lists every load (plan section 13.5).
     *
     * @param grade its core's class
     * @param state ONLINE, OFFLINE or STANDBY
     * @param demandWatts what its core and buffers ask for
     * @param servedWatts what the last solve served its core
     * @param heatPermille its heat against capacity
     * @param alarm its heat band
     * @param tripped whether its heat trip holds
     */
    public record Load(ComponentGrade grade, LoadState state, int demandWatts, int servedWatts, int heatPermille,
            ThermalAlarmLevel alarm, boolean tripped) {
        public Load {
            Objects.requireNonNull(grade, "grade");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(alarm, "alarm");
        }
    }

    /** An installation's state, for Engineering. */
    public enum LoadState {
        /** Served and working. */
        ONLINE,
        /** Not served, inoperative or tripped. */
        OFFLINE,
        /** Stood by from the Transporter console or Engineering. */
        STANDBY
    }

    /** @return the wire form */
    public byte[] encode() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeByte(windows.size());
            for (Window window : windows) {
                out.writeByte(window.region().ordinal());
                out.writeShort(Math.min(Short.MAX_VALUE, window.ticksLeft()));
                out.writeBoolean(window.forTransport());
            }
            out.writeByte(requests.size());
            for (Request request : requests) {
                out.writeLong(request.id());
                out.writeByte(request.region().ordinal());
                out.writeBoolean(request.fromOwnShip());
                out.writeShort(Math.min(Short.MAX_VALUE, request.ticksLeft()));
            }
            out.writeBoolean(autoApprove);
            out.writeByte(loads.size());
            for (Load load : loads) {
                out.writeByte(load.grade().ordinal());
                out.writeByte(load.state().ordinal());
                out.writeInt(load.demandWatts());
                out.writeInt(load.servedWatts());
                out.writeShort(Math.min(Short.MAX_VALUE, load.heatPermille()));
                out.writeByte(load.alarm().ordinal());
                out.writeBoolean(load.tripped());
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /**
     * @param bytes a status's bytes, from the server
     * @return the status
     * @throws IllegalArgumentException when the bytes are not a status this version reads
     */
    public static TransporterShipStatus decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readByte() != VERSION) {
                throw new IllegalArgumentException("unknown transporter status version");
            }
            List<Window> windows = new ArrayList<>();
            for (int i = 0, n = count(in, MAX_WINDOWS); i < n; i++) {
                windows.add(new Window(pick(ShieldRegion.values(), in.readByte()), in.readShort(), in.readBoolean()));
            }
            List<Request> requests = new ArrayList<>();
            for (int i = 0, n = count(in, MAX_REQUESTS); i < n; i++) {
                requests.add(new Request(in.readLong(), pick(ShieldRegion.values(), in.readByte()), in.readBoolean(),
                        in.readShort()));
            }
            boolean autoApprove = in.readBoolean();
            List<Load> loads = new ArrayList<>();
            for (int i = 0, n = count(in, MAX_LOADS); i < n; i++) {
                loads.add(new Load(pick(ComponentGrade.values(), in.readByte()),
                        pick(LoadState.values(), in.readByte()), in.readInt(), in.readInt(), in.readShort(),
                        pick(ThermalAlarmLevel.values(), in.readByte()), in.readBoolean()));
            }
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes after a transporter status");
            }
            return new TransporterShipStatus(windows, requests, autoApprove, loads);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated transporter status", truncated);
        }
    }

    private static int count(DataInputStream in, int max) throws IOException {
        int count = in.readByte();
        if (count < 0 || count > max) {
            throw new IllegalArgumentException("count out of range: " + count);
        }
        return count;
    }

    private static <T> T pick(T[] values, int ordinal) {
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("ordinal out of range: " + ordinal);
        }
        return values[ordinal];
    }
}

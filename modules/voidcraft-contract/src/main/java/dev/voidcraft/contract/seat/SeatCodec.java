package dev.voidcraft.contract.seat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * The seat channels' wire formats (ADR-0130 D4, D5): {@link SeatCommand} upstream and {@link SeatStatusProjection}
 * downstream.
 *
 * <p>Strict in the contract module's usual way: a version first, every enum a range-checked ordinal, every count
 * bounded before anything is allocated, every record revalidating what it decodes, and trailing bytes refused. Every
 * failure is an {@link IllegalArgumentException}, which the server treats as a malformed request and drops.
 */
public final class SeatCodec {

    /** The format version this build writes, and the only one it reads. */
    public static final int VERSION = 1;

    /** The largest seat command on the wire: version, kind, and a designation's token. */
    public static final int MAX_COMMAND_BYTES = 1 + 1 + 8;

    /** The largest seat status on the wire: version, seated, count, and every page at its widest. */
    public static final int MAX_STATUS_BYTES =
            1 + 1 + 1 + SeatPage.values().length * (1 + 1 + SeatStatusProjection.MAX_WORDS * 4);

    private static final int BUTTON = 0;
    private static final int STICK = 1;
    private static final int THROTTLE = 2;
    private static final int DESIGNATE = 3;
    private static final int STAND = 4;
    private static final int RELEASE = 5;
    private static final int TAKE = 6;
    private static final int CLAIM = 7;
    private static final int FLIGHT_STICK = 8;

    /**
     * @param command a request
     * @return its bytes
     */
    public byte[] encode(SeatCommand command) {
        Objects.requireNonNull(command, "command");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(MAX_COMMAND_BYTES);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            if (command instanceof SeatCommand.Button button) {
                out.writeByte(BUTTON);
                out.writeByte(button.page().ordinal());
                out.writeByte(button.button());
            } else if (command instanceof SeatCommand.Stick stick) {
                out.writeByte(STICK);
                out.writeByte(stick.translateX());
                out.writeByte(stick.translateY());
                out.writeByte(stick.translateZ());
                out.writeByte(stick.pitch());
                out.writeByte(stick.yaw());
                out.writeByte(stick.roll());
            } else if (command instanceof SeatCommand.FlightStick flight) {
                out.writeByte(FLIGHT_STICK);
                SeatCommand.Stick stick = flight.stick();
                out.writeByte(stick.translateX());
                out.writeByte(stick.translateY());
                out.writeByte(stick.translateZ());
                out.writeByte(stick.pitch());
                out.writeByte(stick.yaw());
                out.writeByte(stick.roll());
                out.writeByte((flight.stabilization() ? 1 : 0) | (flight.velocityDamping() ? 2 : 0)
                        | (flight.brake() ? 4 : 0));
            } else if (command instanceof SeatCommand.Throttle throttle) {
                out.writeByte(THROTTLE);
                out.writeShort(throttle.permille());
            } else if (command instanceof SeatCommand.Designate designate) {
                out.writeByte(DESIGNATE);
                out.writeLong(designate.contactToken());
            } else if (command instanceof SeatCommand.Stand) {
                out.writeByte(STAND);
            } else if (command instanceof SeatCommand.Release) {
                out.writeByte(RELEASE);
            } else if (command instanceof SeatCommand.Take) {
                out.writeByte(TAKE);
            } else if (command instanceof SeatCommand.Claim claim) {
                out.writeByte(CLAIM);
                out.writeByte(claim.console().ordinal());
                out.writeBoolean(claim.take());
            } else {
                throw new IllegalArgumentException("unknown seat command " + command);
            }
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        return bytes.toByteArray();
    }

    /**
     * @param data bytes from {@link #encode(SeatCommand)}
     * @return the request
     * @throws IllegalArgumentException the bytes are not a valid request
     */
    public SeatCommand decodeCommand(byte[] data) {
        Objects.requireNonNull(data, "data");
        if (data.length > MAX_COMMAND_BYTES) {
            throw new IllegalArgumentException("a seat command is at most " + MAX_COMMAND_BYTES + " bytes");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            version(in);
            int kind = in.readUnsignedByte();
            SeatCommand command = switch (kind) {
                case BUTTON -> new SeatCommand.Button(constant(SeatPage.values(), in.readUnsignedByte()),
                        in.readByte());
                case STICK -> new SeatCommand.Stick(in.readByte(), in.readByte(), in.readByte(), in.readByte(),
                        in.readByte(), in.readByte());
                case THROTTLE -> new SeatCommand.Throttle(in.readUnsignedShort());
                case DESIGNATE -> new SeatCommand.Designate(in.readLong());
                case STAND -> new SeatCommand.Stand();
                case RELEASE -> new SeatCommand.Release();
                case TAKE -> new SeatCommand.Take();
                case CLAIM -> new SeatCommand.Claim(constant(SeatPage.values(), in.readUnsignedByte()),
                        flag(in.readUnsignedByte()));
                case FLIGHT_STICK -> flightStick(in);
                default -> throw new IllegalArgumentException("unknown seat command kind " + kind);
            };
            if (in.available() > 0) {
                throw new IllegalArgumentException("seat command carries trailing bytes");
            }
            return command;
        } catch (IOException truncated) {
            throw new IllegalArgumentException("seat command is truncated", truncated);
        }
    }

    /**
     * @param status a seat's status
     * @return its bytes
     */
    public byte[] encode(SeatStatusProjection status) {
        Objects.requireNonNull(status, "status");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeBoolean(status.seated());
            out.writeByte(status.pages().size());
            for (Map.Entry<SeatPage, int[]> page : status.pages().entrySet()) {
                out.writeByte(page.getKey().ordinal());
                out.writeByte(page.getValue().length);
                for (int word : page.getValue()) {
                    out.writeInt(word);
                }
            }
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        return bytes.toByteArray();
    }

    /**
     * @param data bytes from {@link #encode(SeatStatusProjection)}
     * @return the status
     * @throws IllegalArgumentException the bytes are not a valid status
     */
    public SeatStatusProjection decodeStatus(byte[] data) {
        Objects.requireNonNull(data, "data");
        if (data.length > MAX_STATUS_BYTES) {
            throw new IllegalArgumentException("a seat status is at most " + MAX_STATUS_BYTES + " bytes");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            version(in);
            int seated = in.readUnsignedByte();
            if (seated > 1) {
                throw new IllegalArgumentException("a flag is 0 or 1");
            }
            int count = in.readUnsignedByte();
            if (count > SeatPage.values().length) {
                throw new IllegalArgumentException("more pages than there are pages");
            }
            Map<SeatPage, int[]> pages = new EnumMap<>(SeatPage.class);
            for (int index = 0; index < count; index++) {
                SeatPage page = constant(SeatPage.values(), in.readUnsignedByte());
                int length = in.readUnsignedByte();
                if (length > SeatStatusProjection.MAX_WORDS) {
                    throw new IllegalArgumentException("a page carries at most " + SeatStatusProjection.MAX_WORDS
                            + " words");
                }
                int[] words = new int[length];
                for (int word = 0; word < length; word++) {
                    words[word] = in.readInt();
                }
                if (pages.put(page, words) != null) {
                    throw new IllegalArgumentException("a page is sent twice");
                }
            }
            if (in.available() > 0) {
                throw new IllegalArgumentException("seat status carries trailing bytes");
            }
            return new SeatStatusProjection(pages, seated == 1);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("seat status is truncated", truncated);
        }
    }

    private static boolean flag(int value) {
        if (value > 1) {
            throw new IllegalArgumentException("a flag is 0 or 1");
        }
        return value == 1;
    }

    private static SeatCommand.FlightStick flightStick(DataInputStream in) throws IOException {
        SeatCommand.Stick stick = new SeatCommand.Stick(in.readByte(), in.readByte(), in.readByte(),
                in.readByte(), in.readByte(), in.readByte());
        int flags = in.readUnsignedByte();
        if ((flags & ~7) != 0) {
            throw new IllegalArgumentException("unknown fighter assist flags " + flags);
        }
        return new SeatCommand.FlightStick(stick, (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0);
    }

    private static void version(DataInputStream in) throws IOException {
        int version = in.readUnsignedByte();
        if (version != VERSION) {
            throw new IllegalArgumentException("unsupported seat channel version " + version);
        }
    }

    private static <E extends Enum<E>> E constant(E[] values, int ordinal) {
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("ordinal " + ordinal + " is out of range");
        }
        return values[ordinal];
    }
}

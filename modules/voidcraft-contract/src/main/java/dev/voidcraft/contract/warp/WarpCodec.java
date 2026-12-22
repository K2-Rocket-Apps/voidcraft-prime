package dev.voidcraft.contract.warp;

import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.Check;
import dev.voidcraft.model.warp.Warp.CrewReport;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.EventKind;
import dev.voidcraft.model.warp.Warp.Progress;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Issue #43, ADR-0171 D8: the versioned, strict wire forms of the warp drive's two records.
 * {@code voidcraft:warp_state} carries one ship's {@link CrewReport} to her own crew, and to someone who has just left
 * her that they have; it names systems by their charted names only, and carries no coordinate.
 * {@code voidcraft:warp_event} carries a {@link Warp.Event} to observers near it: what is seen, where, how large the
 * hull is and which way she points, and nothing about her route, her destination, her name or her id.
 *
 * <p>ADR-0171 Amendment 5: the crew record is version 2, which appends the emergency override (whether it is
 * authorised, her coils and her working coils, what still blocks an emergency warp and what it overrides). Version 1
 * records are still read, as a drive with no override and nothing to report about it.</p>
 *
 * <p>ADR-0171 Amendment 7: the crew record is version 3, which appends the ship it is about (by the engine's id, which
 * is how her crew's clients already know the hull they stand on) and whether the player is aboard her. A record to
 * someone who has left her carries that and nothing about her drive. Versions 1 and 2 are still read, as records to
 * someone aboard a ship they do not name.</p>
 *
 * <p>ADR-0171 Amendment 9: the event record is version 2: the hull's own box, attitude and velocity in place of a
 * radius and a heading, which picture the event belongs to, and how far on that picture is. Version 1 is still read, as
 * a ship of the usual proportions seen from the first moment.</p>
 */
public final class WarpCodec {

    /** The first wire version: the crew record's before ADR-0171 Amendment 5, the event record's before Amendment 9. */
    public static final int VERSION = 1;
    /** The wire version that appended the emergency override to the crew record (ADR-0171 Amendment 5). */
    public static final int STATE_V2 = 2;
    /** The wire version the crew record carries (ADR-0171 Amendment 7). */
    public static final int STATE_VERSION = 3;
    /** The largest version 1 crew record: version, request, five enums, two names, counters, the eta and checks. */
    public static final int MAX_STATE_V1_BYTES = 1 + 8 + 5 + 2 * (2 + 3 * Progress.MAX_NAME) + 4 * 2 + 8 + 2 * 4 + 1
            + 2 * Progress.MAX_CHECKS;
    /** The largest version 2 crew record: version 1's, then the override flag, two coil counts, block and overrides. */
    public static final int MAX_STATE_V2_BYTES = MAX_STATE_V1_BYTES + 1 + 2 * 2 + 1 + 1 + Progress.MAX_OVERRIDES;
    /** The largest crew record: version 2's, then the ship and whether the player is aboard her. */
    public static final int MAX_STATE_BYTES = MAX_STATE_V2_BYTES + 8 + 1;
    /** The wire version the event record carries (ADR-0171 Amendment 9). */
    public static final int EVENT_VERSION = 2;
    /** The version 1 event record: version, kind, three doubles, three floats. */
    public static final int EVENT_V1_BYTES = 1 + 1 + 3 * 8 + 3 * 4;
    /** The event record: version, kind, picture; place, box, attitude and velocity; the override and the moment. */
    public static final int EVENT_BYTES = 1 + 1 + 8 + 3 * 8 + 3 * 4 + 4 * 8 + 3 * 4 + 1 + 2;

    /**
     * @param report a crew record
     * @return its bytes
     */
    public byte[] encode(CrewReport report) {
        Progress progress = Objects.requireNonNull(report, "report").progress();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(96);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(STATE_VERSION);
            out.writeLong(progress.request());
            out.writeByte(progress.state().ordinal());
            out.writeByte(progress.refusal().ordinal());
            out.writeByte(progress.dropCause().ordinal());
            out.writeBoolean(progress.confirmed());
            text(out, progress.fromName(), Progress.MAX_NAME);
            text(out, progress.toName(), Progress.MAX_NAME);
            out.writeShort(progress.chargePermille());
            out.writeShort(progress.coilHeatPermille());
            out.writeShort(progress.progressPermille());
            out.writeLong(progress.etaTicks());
            out.writeFloat(progress.headingX());
            out.writeFloat(progress.headingZ());
            out.writeByte(progress.checks().size());
            for (Check check : progress.checks()) {
                out.writeByte(check.check().ordinal());
                out.writeBoolean(check.passes());
            }
            out.writeBoolean(progress.emergency());
            out.writeShort(progress.coils());
            out.writeShort(progress.functionalCoils());
            out.writeByte(progress.emergencyBlock().ordinal());
            out.writeByte(progress.overridden().size());
            for (Refusal overridden : progress.overridden()) {
                out.writeByte(overridden.ordinal());
            }
            out.writeLong(report.ship());
            out.writeBoolean(report.aboard());
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        byte[] encoded = bytes.toByteArray();
        if (encoded.length > MAX_STATE_BYTES) {
            throw new IllegalArgumentException("warp progress exceeds its budget");
        }
        return encoded;
    }

    /**
     * @param bytes a crew record's bytes
     * @return the record
     * @throws IllegalArgumentException when the bytes are not exactly one valid record
     */
    public CrewReport decodeState(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MAX_STATE_BYTES) {
            throw new IllegalArgumentException("warp progress exceeds its budget");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version = in.readUnsignedByte();
            int budget = switch (version) {
                case VERSION -> MAX_STATE_V1_BYTES;
                case STATE_V2 -> MAX_STATE_V2_BYTES;
                case STATE_VERSION -> MAX_STATE_BYTES;
                default -> throw new IllegalArgumentException("unsupported warp progress version");
            };
            if (bytes.length > budget) {
                throw new IllegalArgumentException("warp progress exceeds its budget");
            }
            long request = in.readLong();
            State state = of(State.values(), in.readUnsignedByte());
            Refusal refusal = of(Refusal.values(), in.readUnsignedByte());
            DropCause cause = of(DropCause.values(), in.readUnsignedByte());
            boolean confirmed = in.readBoolean();
            String from = text(in, Progress.MAX_NAME);
            String to = text(in, Progress.MAX_NAME);
            int charge = in.readUnsignedShort();
            int heat = in.readUnsignedShort();
            int progress = in.readUnsignedShort();
            long eta = in.readLong();
            float headingX = in.readFloat();
            float headingZ = in.readFloat();
            int count = in.readUnsignedByte();
            if (count > Progress.MAX_CHECKS) {
                throw new IllegalArgumentException("too many warp checks");
            }
            List<Check> checks = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                checks.add(new Check(of(Refusal.values(), in.readUnsignedByte()), in.readBoolean()));
            }
            boolean emergency = false;
            int coils = 0;
            int functional = 0;
            Refusal block = Refusal.NONE;
            List<Refusal> overridden = new ArrayList<>();
            if (version >= STATE_V2) {
                emergency = in.readBoolean();
                coils = in.readUnsignedShort();
                functional = in.readUnsignedShort();
                block = of(Refusal.values(), in.readUnsignedByte());
                int overrides = in.readUnsignedByte();
                if (overrides > Progress.MAX_OVERRIDES) {
                    throw new IllegalArgumentException("too many overridden warp restrictions");
                }
                for (int i = 0; i < overrides; i++) {
                    overridden.add(of(Refusal.values(), in.readUnsignedByte()));
                }
            }
            long ship = CrewReport.UNKNOWN_SHIP;
            boolean aboard = true;
            if (version >= STATE_VERSION) {
                ship = in.readLong();
                aboard = in.readBoolean();
            }
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing warp progress bytes");
            }
            return new CrewReport(ship, aboard, new Progress(request, state, refusal, cause, from, to, charge, heat,
                    progress, eta, confirmed, headingX, headingZ, checks, emergency, coils, functional, block,
                    overridden));
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated warp progress", truncated);
        }
    }

    /**
     * @param event an observer's event
     * @return its bytes
     */
    public byte[] encode(Warp.Event event) {
        Warp.Sighting ship = Objects.requireNonNull(event, "event").ship();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(EVENT_BYTES);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(EVENT_VERSION);
            out.writeByte(event.kind().ordinal());
            out.writeLong(event.show());
            out.writeDouble(ship.x());
            out.writeDouble(ship.y());
            out.writeDouble(ship.z());
            out.writeFloat(ship.halfBeam());
            out.writeFloat(ship.halfHeight());
            out.writeFloat(ship.halfLength());
            out.writeDouble(ship.attitude().x());
            out.writeDouble(ship.attitude().y());
            out.writeDouble(ship.attitude().z());
            out.writeDouble(ship.attitude().w());
            out.writeFloat(ship.velocityX());
            out.writeFloat(ship.velocityY());
            out.writeFloat(ship.velocityZ());
            out.writeBoolean(event.emergency());
            out.writeShort(event.moment());
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /**
     * @param bytes an event's bytes
     * @return the event
     * @throws IllegalArgumentException when the bytes are not exactly one valid event
     */
    public Warp.Event decodeEvent(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version = in.readUnsignedByte();
            if (version != VERSION && version != EVENT_VERSION) {
                throw new IllegalArgumentException("unsupported warp event version");
            }
            int size = version == VERSION ? EVENT_V1_BYTES : EVENT_BYTES;
            if (bytes.length != size) {
                throw new IllegalArgumentException("a warp event is " + size + " bytes, got " + bytes.length);
            }
            EventKind kind = of(EventKind.values(), in.readUnsignedByte());
            if (version == VERSION) {
                return new Warp.Event(kind, in.readDouble(), in.readDouble(), in.readDouble(), in.readFloat(),
                        in.readFloat(), in.readFloat());
            }
            long show = in.readLong();
            Warp.Sighting ship = new Warp.Sighting(in.readDouble(), in.readDouble(), in.readDouble(), in.readFloat(),
                    in.readFloat(), in.readFloat(), new Rotation(in.readDouble(), in.readDouble(), in.readDouble(),
                            in.readDouble()), in.readFloat(), in.readFloat(), in.readFloat());
            return new Warp.Event(kind, show, ship, in.readBoolean(), in.readUnsignedShort());
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated warp event", truncated);
        }
    }

    private static <E extends Enum<E>> E of(E[] values, int ordinal) {
        if (ordinal >= values.length) {
            throw new IllegalArgumentException("unknown enumeration value " + ordinal);
        }
        return values[ordinal];
    }

    private static void text(DataOutputStream out, String value, int maxChars) throws IOException {
        if (value.length() > maxChars) {
            throw new IllegalArgumentException("text exceeds " + maxChars);
        }
        byte[] utf8 = value.getBytes(StandardCharsets.UTF_8);
        out.writeShort(utf8.length);
        out.write(utf8);
    }

    private static String text(DataInputStream in, int maxChars) throws IOException {
        int length = in.readUnsignedShort();
        if (length > 3 * maxChars) {
            throw new IllegalArgumentException("text too long");
        }
        byte[] utf8 = in.readNBytes(length);
        if (utf8.length != length) {
            throw new IOException("truncated text");
        }
        String value;
        try {
            value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(utf8)).toString();
        } catch (CharacterCodingException malformed) {
            throw new IllegalArgumentException("malformed text", malformed);
        }
        if (value.length() > maxChars) {
            throw new IllegalArgumentException("text exceeds " + maxChars);
        }
        return value;
    }
}

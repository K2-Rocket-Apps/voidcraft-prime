package dev.voidcraft.contract.warp;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.Check;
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
 * {@code voidcraft:warp_state} carries one ship's {@link Progress} to her own crew and nobody else; it names systems by
 * their charted names only, and carries no coordinate or ship identity. {@code voidcraft:warp_event} carries a
 * {@link Warp.Event} to observers near it: what happened, where and which way, and nothing about the route or the ship.
 *
 * <p>ADR-0171 Amendment 5: the crew record is version 2, which appends the emergency override (whether it is
 * authorised, her coils and her working coils, what still blocks an emergency warp and what it overrides). Version 1
 * records are still read, as a drive with no override and nothing to report about it; the event record is unchanged
 * and stays version 1.</p>
 *
 * <p>Version 3 appends the leg's length in metres, so her sensors can read the speed and the distance going by in
 * transit. Versions 1 and 2 are still read, with no length (no speed is shown).</p>
 *
 * <p>Version 4 appends which way she goes to warp, and the event record's version 2 does too. Older records of both are
 * still read, as an ordinary warp.</p>
 *
 * <p>Version 5 (ADR-0185) appends the factor she flies at, her top factor and the drives she can choose now, a byte
 * each. Version 4 is still read, as no factor said and Warp alone offered.</p>
 */
public final class WarpCodec {

    /** The wire version the event record carries, and the crew record carried before ADR-0171 Amendment 5. */
    public static final int VERSION = 1;
    /** The wire version the crew record carried for ADR-0171 Amendment 5, still read. */
    public static final int STATE_V2 = 2;
    /** The wire version the crew record carries: version 4's, then the factor, the top factor and the drives. */
    public static final int STATE_VERSION = 5;
    /** The crew record before the kind of warp was said. */
    private static final int STATE_V3 = 3;
    /** The crew record before the factor was said (ADR-0185). */
    private static final int STATE_V4 = 4;
    /** The event record: version 2 says which way she goes to warp. Version 1 is still read, as an ordinary warp. */
    public static final int EVENT_VERSION = 2;
    /** The largest version 1 crew record: version, request, five enums, two names, counters, the eta and checks. */
    public static final int MAX_STATE_V1_BYTES = 1 + 8 + 5 + 2 * (2 + 3 * Progress.MAX_NAME) + 4 * 2 + 8 + 2 * 4 + 1
            + 2 * Progress.MAX_CHECKS;
    /** The largest crew record: version 1's, then the override flag, two coil counts, the block and the overrides. */
    public static final int MAX_STATE_BYTES = MAX_STATE_V1_BYTES + 1 + 2 * 2 + 1 + 1 + Progress.MAX_OVERRIDES + 8 + 1
            + 3;
    /** The version 1 event record: version, kind, three doubles, three floats. */
    public static final int EVENT_V1_BYTES = 1 + 1 + 3 * 8 + 3 * 4;
    /** The event record: version 1's, then the kind of warp. */
    public static final int EVENT_BYTES = EVENT_V1_BYTES + 1;

    /**
     * @param progress a crew record
     * @return its bytes
     */
    public byte[] encode(Progress progress) {
        Objects.requireNonNull(progress, "progress");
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
            out.writeDouble(progress.legMetres());
            out.writeByte(progress.kind().ordinal());
            out.writeByte(progress.factor());
            out.writeByte(progress.topFactor());
            out.writeByte(progress.drives());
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
    public Progress decodeState(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MAX_STATE_BYTES) {
            throw new IllegalArgumentException("warp progress exceeds its budget");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version = in.readUnsignedByte();
            if (version != VERSION && version != STATE_V2 && version != STATE_V3 && version != STATE_V4
                    && version != STATE_VERSION) {
                throw new IllegalArgumentException("unsupported warp progress version");
            }
            if (version == VERSION && bytes.length > MAX_STATE_V1_BYTES) {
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
            double legMetres = version >= STATE_V3 ? in.readDouble() : 0;
            Warp.Kind way = version >= STATE_V4 ? of(Warp.Kind.values(), in.readUnsignedByte()) : Warp.Kind.NORMAL;
            int factor = version >= STATE_VERSION ? in.readUnsignedByte() : 0;
            int top = version >= STATE_VERSION ? in.readUnsignedByte() : 0;
            int drives = version >= STATE_VERSION ? in.readUnsignedByte() : 1;
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing warp progress bytes");
            }
            return new Progress(request, state, refusal, cause, from, to, charge, heat, progress, eta, confirmed,
                    headingX, headingZ, checks, emergency, coils, functional, block, overridden, legMetres, way,
                    factor, top, drives);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated warp progress", truncated);
        }
    }

    /**
     * @param event an observer's event
     * @return its bytes
     */
    public byte[] encode(Warp.Event event) {
        Objects.requireNonNull(event, "event");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(EVENT_BYTES);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(EVENT_VERSION);
            out.writeByte(event.kind().ordinal());
            out.writeDouble(event.x());
            out.writeDouble(event.y());
            out.writeDouble(event.z());
            out.writeFloat(event.radius());
            out.writeFloat(event.headingX());
            out.writeFloat(event.headingZ());
            out.writeByte(event.way().ordinal());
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
        if (bytes.length != EVENT_BYTES && bytes.length != EVENT_V1_BYTES) {
            throw new IllegalArgumentException("a warp event is " + EVENT_BYTES + " bytes, got " + bytes.length);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readUnsignedByte() != (bytes.length == EVENT_V1_BYTES ? VERSION : EVENT_VERSION)) {
                throw new IllegalArgumentException("unsupported warp event version");
            }
            EventKind kind = of(EventKind.values(), in.readUnsignedByte());
            return new Warp.Event(kind, in.readDouble(), in.readDouble(), in.readDouble(), in.readFloat(),
                    in.readFloat(), in.readFloat(), bytes.length == EVENT_V1_BYTES ? Warp.Kind.NORMAL
                    : of(Warp.Kind.values(), in.readUnsignedByte()));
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

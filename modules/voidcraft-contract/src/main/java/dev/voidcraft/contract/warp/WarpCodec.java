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
    /** The crew record of ADR-0185: version 4's, then the factor, the top factor and the drives. Still read. */
    public static final int STATE_V5 = 5;
    /** The wire version the crew record carries: version 5's, then what her move is waiting for. */
    public static final int STATE_VERSION = 6;
    /** The crew record before the kind of warp was said. */
    private static final int STATE_V3 = 3;
    /** The crew record before the factor was said (ADR-0185). */
    private static final int STATE_V4 = 4;
    /**
     * The event record: version 2 says which way she goes to warp, version 3 a turbulence's seed. Versions 1 and 2 are
     * still read, version 1 as an ordinary warp, both with no seed.
     */
    public static final int EVENT_VERSION = 3;
    /** The event record that said which way but no seed. */
    private static final int EVENT_V2 = 2;
    /** The largest version 1 crew record: version, request, five enums, two names, counters, the eta and checks. */
    public static final int MAX_STATE_V1_BYTES = 1 + 8 + 5 + 2 * (2 + 3 * Progress.MAX_NAME) + 4 * 2 + 8 + 2 * 4 + 1
            + 2 * Progress.MAX_CHECKS;
    /** The largest crew record: version 1's, then the override flag, two coil counts, the block and the overrides. */
    public static final int MAX_STATE_BYTES = MAX_STATE_V1_BYTES + 1 + 2 * 2 + 1 + 1 + Progress.MAX_OVERRIDES + 8 + 1
            + 3 + 1;
    /** The version 1 event record: version, kind, three doubles, three floats. */
    public static final int EVENT_V1_BYTES = 1 + 1 + 3 * 8 + 3 * 4;
    /** The version 2 event record: version 1's, then the kind of warp. */
    public static final int EVENT_V2_BYTES = EVENT_V1_BYTES + 1;
    /** The event record: version 2's, then the seed. */
    public static final int EVENT_BYTES = EVENT_V2_BYTES + 8;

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
            out.writeByte(progress.waiting().ordinal());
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
                    && version != STATE_V5 && version != STATE_VERSION) {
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
            int factor = version >= STATE_V5 ? in.readUnsignedByte() : 0;
            int top = version >= STATE_V5 ? in.readUnsignedByte() : 0;
            int drives = version >= STATE_V5 ? in.readUnsignedByte() : 1;
            Warp.Waiting waiting = version >= STATE_VERSION ? of(Warp.Waiting.values(), in.readUnsignedByte())
                    : Warp.Waiting.NONE;
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing warp progress bytes");
            }
            return new Progress(request, state, refusal, cause, from, to, charge, heat, progress, eta, confirmed,
                    headingX, headingZ, checks, emergency, coils, functional, block, overridden, legMetres, way,
                    factor, top, drives, waiting);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated warp progress", truncated);
        }
    }

    /** The group record's wire version: 2 adds each mate's side (ADR-0187); version 1 is still read. */
    public static final int GROUP_VERSION = 2;
    /** One mate on the wire in version 1: her engine id, her place and her beat. */
    private static final int MATE_V1_BYTES = 8 + 1 + 4;
    /** One mate on the wire: her engine id, her place, her beat and her side. */
    private static final int MATE_BYTES = MATE_V1_BYTES + 1;
    /** The largest group record: version, the ship aboard, the count and seven mates. */
    public static final int MAX_GROUP_BYTES = 1 + 8 + 1 + Warp.Mate.PLACES * MATE_BYTES;

    /**
     * @param group the group a crew's ship goes to warp in
     * @return its bytes
     */
    public byte[] encode(Warp.Group group) {
        Objects.requireNonNull(group, "group");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(MAX_GROUP_BYTES);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(GROUP_VERSION);
            out.writeLong(group.ship());
            out.writeByte(group.mates().size());
            for (Warp.Mate mate : group.mates()) {
                out.writeLong(mate.ship());
                out.writeByte(mate.place());
                out.writeFloat((float) mate.beatSeconds());
                out.writeByte(mate.side());
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /**
     * @param bytes a group record's bytes
     * @return the group
     * @throws IllegalArgumentException when the bytes are not exactly one valid group record
     */
    public Warp.Group decodeGroup(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length < 10 || bytes.length > MAX_GROUP_BYTES) {
            throw new IllegalArgumentException("a warp group is 10 to " + MAX_GROUP_BYTES + " bytes, got "
                    + bytes.length);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version = in.readUnsignedByte();
            if (version != 1 && version != GROUP_VERSION) {
                throw new IllegalArgumentException("unsupported warp group version");
            }
            long ship = in.readLong();
            int count = in.readUnsignedByte();
            int each = version == 1 ? MATE_V1_BYTES : MATE_BYTES;
            if (bytes.length != 10 + count * each) {
                throw new IllegalArgumentException("a warp group of " + count + " is " + (10 + count * each)
                        + " bytes, got " + bytes.length);
            }
            List<Warp.Mate> mates = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                long id = in.readLong();
                int place = in.readUnsignedByte();
                float beat = in.readFloat();
                mates.add(new Warp.Mate(id, place, beat, version == 1 ? Warp.Mate.FORMATION : in.readUnsignedByte()));
            }
            return new Warp.Group(ship, mates);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated warp group", truncated);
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
            out.writeLong(event.seed());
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
        int version = bytes.length == EVENT_BYTES ? EVENT_VERSION : bytes.length == EVENT_V2_BYTES ? EVENT_V2
                : bytes.length == EVENT_V1_BYTES ? VERSION : -1;
        if (version < 0) {
            throw new IllegalArgumentException("a warp event is " + EVENT_BYTES + " bytes, got " + bytes.length);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readUnsignedByte() != version) {
                throw new IllegalArgumentException("unsupported warp event version");
            }
            EventKind kind = of(EventKind.values(), in.readUnsignedByte());
            double x = in.readDouble();
            double y = in.readDouble();
            double z = in.readDouble();
            float radius = in.readFloat();
            float headingX = in.readFloat();
            float headingZ = in.readFloat();
            Warp.Kind way = version == VERSION ? Warp.Kind.NORMAL : of(Warp.Kind.values(), in.readUnsignedByte());
            long seed = version == EVENT_VERSION ? in.readLong() : 0;
            return new Warp.Event(kind, x, y, z, radius, headingX, headingZ, way, seed);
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

    /**
     * ADR-0187: the breach cue's wire version. Version 3 has version 2's bytes and alone may carry the stages appended
     * after it ({@link Warp.BreachStage#HELD}, {@link Warp.BreachStage#FREE}); every other cue is still written as
     * version 2, so a client that reads only version 2 loses only the cues it could not know.
     */
    public static final int BREACH_VERSION = 3;
    /** The breach cue before a held tear and a guest let go: every stage up to {@link Warp.BreachStage#GOT_AWAY}. */
    public static final int BREACH_V2 = 2;
    /**
     * A breach cue's exact size: version, stage, role, both engine ids, side, three shorts, then (version 2) her berth,
     * her turn and how many come as bytes and the longest of them as a short.
     */
    public static final int BREACH_BYTES = 1 + 1 + 1 + 8 + 8 + 1 + 2 + 2 + 2 + 1 + 1 + 1 + 2;

    /**
     * @param cue one cue of a break-in
     * @return its bytes
     */
    public byte[] encode(Warp.Breach cue) {
        Objects.requireNonNull(cue, "cue");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(BREACH_BYTES);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(cue.stage().compareTo(Warp.BreachStage.GOT_AWAY) > 0 ? BREACH_VERSION : BREACH_V2);
            out.writeByte(cue.stage().ordinal());
            out.writeByte(cue.role().ordinal());
            out.writeLong(cue.host());
            out.writeLong(cue.guest());
            out.writeByte(cue.side());
            out.writeShort(cue.tearInTicks());
            out.writeShort(cue.shakePermille());
            out.writeShort(cue.shakeTicks());
            out.writeByte(cue.berth());
            out.writeByte(cue.order());
            out.writeByte(cue.together());
            out.writeShort(cue.longest());
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /**
     * @param bytes a breach cue's bytes
     * @return the cue
     * @throws IllegalArgumentException when the bytes are not exactly one valid cue
     */
    public Warp.Breach decodeBreach(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length != BREACH_BYTES) {
            throw new IllegalArgumentException("a warp breach cue is " + BREACH_BYTES + " bytes, got "
                    + bytes.length);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version = in.readUnsignedByte();
            if (version != BREACH_V2 && version != BREACH_VERSION) {
                throw new IllegalArgumentException("unsupported warp breach version");
            }
            Warp.BreachStage stage = of(Warp.BreachStage.values(), in.readUnsignedByte());
            if (version == BREACH_V2 && stage.compareTo(Warp.BreachStage.GOT_AWAY) > 0) {
                throw new IllegalArgumentException("a version 2 warp breach cue has no stage " + stage);
            }
            Warp.BreachRole role = of(Warp.BreachRole.values(), in.readUnsignedByte());
            long host = in.readLong();
            long guest = in.readLong();
            int side = in.readUnsignedByte();
            return new Warp.Breach(stage, role, host, guest, side, in.readUnsignedShort(), in.readUnsignedShort(),
                    in.readUnsignedShort(), in.readUnsignedByte(), in.readUnsignedByte(), in.readUnsignedByte(),
                    in.readUnsignedShort());
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated warp breach cue", truncated);
        }
    }
}

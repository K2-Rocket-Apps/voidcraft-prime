package dev.voidcraft.contract.warp;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFieldReading;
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
 * ADR-0186: the warp scanner picture's wire form, {@code voidcraft:warp_scan}, versioned and bounded. What a class may
 * not read is not written: an unread name is two bytes of nothing, an unread choice a cleared flag.
 */
public final class WarpScanCodec {

    /** The wire version: 3 since a capital reading carries her set and top factor with her coils. */
    public static final int VERSION = 3;

    private static final int NONE = 255;
    private static final int BAND = 1;
    private static final int SPINNING = 2;
    private static final int COILS = 4;
    private static final int KIND = 8;

    /** The most one row takes: names at their longest, three bytes a char. */
    public static final int MAX_ROW_BYTES = 4 + 2 + 1 + 4 + 1 + 1 + 2 + 1 + 1 + 1 + 1
            + 2 * (2 + 3 * WarpFieldReading.NAME_LIMIT) + 8 + 1;

    /** The most one wake takes. */
    public static final int MAX_WAKE_BYTES = 4 + 2 + 1 + 4 + 1 + (2 + 3 * WarpFieldReading.NAME_LIMIT) + 4 + 1;

    /** The most an INTERCEPT answer takes, with its presence byte. */
    public static final int MAX_INTERCEPT_BYTES = 1 + 4 + 1 + (2 + 3 * WarpFieldReading.NAME_LIMIT) + 8 + 8 + 8 + 1 + 1;

    /** The most one picture takes. */
    public static final int MAX_BYTES = 1 + 1 + 1 + 1 + WarpScanProjection.MAX_ROWS * MAX_ROW_BYTES + 1
            + WarpScanProjection.MAX_WAKES * MAX_WAKE_BYTES + MAX_INTERCEPT_BYTES;

    /**
     * @param picture a picture
     * @return its bytes
     */
    public byte[] encode(WarpScanProjection picture) {
        Objects.requireNonNull(picture, "picture");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeByte(picture.status().ordinal());
            out.writeByte(picture.grade().map(Enum::ordinal).orElse(NONE));
            out.writeByte(picture.rows().size());
            for (WarpScanProjection.Row row : picture.rows()) {
                out.writeInt(row.handle());
                out.writeShort(row.bearingDegrees());
                out.writeByte(row.elevationDegrees());
                out.writeInt(row.rangeMetres());
                int flags = (row.band().isPresent() ? BAND : 0) | (row.spinningUp() ? SPINNING : 0)
                        | (row.coilClass().isPresent() ? COILS : 0) | (row.kind().isPresent() ? KIND : 0);
                out.writeByte(flags);
                if (row.band().isPresent()) {
                    out.writeByte(row.band().get().ordinal());
                    out.writeShort(row.chargePermille());
                }
                if (row.coilClass().isPresent()) {
                    out.writeByte(row.coilClass().get().ordinal());
                    out.writeByte(row.coils());
                    // Her factors are read with her coils, from a capital scanner up: 0 and 0 when not read.
                    out.writeByte(row.setFactor());
                    out.writeByte(row.topFactor());
                }
                out.writeUTF(row.fromName());
                out.writeUTF(row.toName());
                out.writeLong(row.etaTicks());
                if (row.kind().isPresent()) {
                    out.writeByte(row.kind().get().ordinal());
                }
            }
            out.writeByte(picture.wakes().size());
            for (WarpScanProjection.WakeRow wake : picture.wakes()) {
                out.writeInt(wake.handle());
                out.writeShort(wake.bearingDegrees());
                out.writeByte(wake.elevationDegrees());
                out.writeInt(wake.rangeMetres());
                out.writeByte(wake.end().ordinal());
                out.writeUTF(wake.otherName());
                out.writeInt(wake.ageTicks());
                out.writeByte(wake.kind().ordinal());
            }
            out.writeBoolean(picture.intercept().isPresent());
            if (picture.intercept().isPresent()) {
                WarpScanProjection.Intercept answer = picture.intercept().get();
                out.writeInt(answer.handle());
                out.writeByte(answer.refusal().ordinal());
                out.writeUTF(answer.toName());
                out.writeLong(answer.yourArrivalTicks());
                out.writeLong(answer.herArrivalTicks());
                out.writeLong(answer.marginTicks());
                out.writeBoolean(answer.exact());
                out.writeByte(answer.stops());
                out.writeBoolean(answer.slowFirst());
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        byte[] encoded = bytes.toByteArray();
        if (encoded.length > MAX_BYTES) {
            throw new IllegalArgumentException("warp scan picture exceeds its budget");
        }
        return encoded;
    }

    /**
     * @param bytes a picture's bytes
     * @return the picture
     * @throws IllegalArgumentException when the bytes are not exactly one valid picture
     */
    public WarpScanProjection decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("warp scan picture is empty or exceeds its budget");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readUnsignedByte() != VERSION) {
                throw new IllegalArgumentException("unsupported warp scan version");
            }
            WarpScanProjection.Status status = constant(WarpScanProjection.Status.values(), in.readUnsignedByte());
            int gradeCode = in.readUnsignedByte();
            Optional<ComponentGrade> grade = gradeCode == NONE ? Optional.empty()
                    : Optional.of(constant(ComponentGrade.values(), gradeCode));
            int count = in.readUnsignedByte();
            if (count > WarpScanProjection.MAX_ROWS) {
                throw new IllegalArgumentException("too many warp scan rows");
            }
            List<WarpScanProjection.Row> rows = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                int handle = in.readInt();
                int bearing = in.readUnsignedShort();
                int elevation = in.readByte();
                int range = in.readInt();
                int flags = in.readUnsignedByte();
                if ((flags & ~(BAND | SPINNING | COILS | KIND)) != 0) {
                    throw new IllegalArgumentException("unknown warp scan flags");
                }
                Optional<Warp.State> band = Optional.empty();
                int charge = WarpFieldReading.UNKNOWN;
                if ((flags & BAND) != 0) {
                    band = Optional.of(constant(Warp.State.values(), in.readUnsignedByte()));
                    charge = in.readShort();
                }
                Optional<ComponentGrade> coilClass = Optional.empty();
                int coils = 0;
                int setFactor = 0;
                int topFactor = 0;
                if ((flags & COILS) != 0) {
                    coilClass = Optional.of(constant(ComponentGrade.values(), in.readUnsignedByte()));
                    coils = in.readUnsignedByte();
                    setFactor = in.readUnsignedByte();
                    topFactor = in.readUnsignedByte();
                }
                String from = in.readUTF();
                String to = in.readUTF();
                long eta = in.readLong();
                Optional<Warp.Kind> kind = (flags & KIND) == 0 ? Optional.empty()
                        : Optional.of(constant(Warp.Kind.values(), in.readUnsignedByte()));
                rows.add(new WarpScanProjection.Row(handle, bearing, elevation, range, band, charge,
                        (flags & SPINNING) != 0, coilClass, coils, from, to, eta, kind, setFactor, topFactor));
            }
            int wakeCount = in.readUnsignedByte();
            if (wakeCount > WarpScanProjection.MAX_WAKES) {
                throw new IllegalArgumentException("too many warp wakes");
            }
            List<WarpScanProjection.WakeRow> wakes = new ArrayList<>(wakeCount);
            for (int i = 0; i < wakeCount; i++) {
                int handle = in.readInt();
                int bearing = in.readUnsignedShort();
                int elevation = in.readByte();
                int range = in.readInt();
                WarpScanProjection.WakeEnd end = constant(WarpScanProjection.WakeEnd.values(),
                        in.readUnsignedByte());
                String other = in.readUTF();
                int age = in.readInt();
                Warp.Kind kind = constant(Warp.Kind.values(), in.readUnsignedByte());
                wakes.add(new WarpScanProjection.WakeRow(handle, bearing, elevation, range, end, other, age, kind));
            }
            Optional<WarpScanProjection.Intercept> intercept = Optional.empty();
            int present = in.readUnsignedByte();
            if (present > 1) {
                throw new IllegalArgumentException("invalid intercept presence");
            }
            if (present == 1) {
                int handle = in.readInt();
                Warp.Refusal refusal = constant(Warp.Refusal.values(), in.readUnsignedByte());
                String to = in.readUTF();
                long yours = in.readLong();
                long hers = in.readLong();
                long margin = in.readLong();
                int exact = in.readUnsignedByte();
                if (exact > 1) {
                    throw new IllegalArgumentException("invalid intercept flag");
                }
                int stops = in.readUnsignedByte();
                int slowFirst = in.readUnsignedByte();
                if (slowFirst > 1) {
                    throw new IllegalArgumentException("invalid intercept flag");
                }
                intercept = Optional.of(new WarpScanProjection.Intercept(handle, refusal, to, yours, hers, margin,
                        exact == 1, stops, slowFirst == 1));
            }
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing warp scan bytes");
            }
            return new WarpScanProjection(status, grade, rows, wakes, intercept);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated warp scan picture", truncated);
        }
    }

    private static <T> T constant(T[] values, int code) {
        if (code < 0 || code >= values.length) {
            throw new IllegalArgumentException("unknown warp scan code " + code);
        }
        return values[code];
    }
}

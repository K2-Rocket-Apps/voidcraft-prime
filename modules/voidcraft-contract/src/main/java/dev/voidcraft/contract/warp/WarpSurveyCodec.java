package dev.voidcraft.contract.warp;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.survey.SurveyAheadStatus;
import dev.voidcraft.model.survey.SurveyInstrument;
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
 * ADR-0193: the survey-ahead picture's wire form, {@code voidcraft:warp_survey}, versioned and bounded. Every key and
 * name is printable ASCII, so each is one byte a character on the wire; the same picture is always the same bytes, so
 * the server skips a resend by comparing them.
 */
public final class WarpSurveyCodec {

    /** The wire version: 2 added why her instruments are or are not reading, right after it. */
    public static final int VERSION = 2;

    private static final int KEY_BYTES = 2 * (2 + CelestialKey.MAX_REPLICABLE_PART_CHARS);
    private static final int PLACE_BYTES = KEY_BYTES + 2 + Destination.MAX_NAME_CHARS;
    private static final int PROGRESS_BYTES = 1 + 1 + 2 + 1;
    private static final int TOWARD_BYTES = KEY_BYTES + 2 * PLACE_BYTES + 1 + 1
            + WarpSurveyProjection.MAX_INSTRUMENTS * PROGRESS_BYTES;
    private static final int FIND_BYTES = PLACE_BYTES + 1 + 1 + 1 + 8 + 1;

    /** The most one picture takes: version, status, survey flag, survey, finds, omitted count and tick. */
    public static final int MAX_BYTES =
            1 + 1 + 1 + TOWARD_BYTES + 1 + WarpSurveyProjection.MAX_FINDS * FIND_BYTES + 4 + 8;

    /**
     * @param picture a picture
     * @return its bytes
     */
    public byte[] encode(WarpSurveyProjection picture) {
        Objects.requireNonNull(picture, "picture");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeByte(picture.status().ordinal());
            out.writeBoolean(picture.survey().isPresent());
            if (picture.survey().isPresent()) {
                WarpSurveyProjection.Toward toward = picture.survey().get();
                writeKey(out, toward.lane());
                writePlace(out, toward.from());
                writePlace(out, toward.toward());
                out.writeBoolean(toward.underway());
                out.writeByte(toward.instruments().size());
                for (WarpSurveyProjection.Progress progress : toward.instruments()) {
                    out.writeByte(progress.instrument().ordinal());
                    out.writeByte(progress.grade().ordinal());
                    out.writeShort(progress.donePermille());
                    out.writeBoolean(progress.reading());
                }
            }
            out.writeByte(picture.finds().size());
            for (WarpSurveyProjection.Find find : picture.finds()) {
                writePlace(out, find.destination());
                out.writeByte(find.level().ordinal());
                out.writeByte(find.instrument().ordinal());
                out.writeByte(find.grade().ordinal());
                out.writeLong(find.tick());
                out.writeBoolean(find.current());
            }
            out.writeInt(picture.omittedFinds());
            out.writeLong(picture.asOfTick());
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        byte[] encoded = bytes.toByteArray();
        if (encoded.length > MAX_BYTES) {
            throw new IllegalArgumentException("warp survey picture exceeds its budget");
        }
        return encoded;
    }

    /**
     * @param bytes a picture's bytes
     * @return the picture
     * @throws IllegalArgumentException when the bytes are not exactly one valid picture
     */
    public WarpSurveyProjection decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("warp survey picture is empty or exceeds its budget");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readUnsignedByte() != VERSION) {
                throw new IllegalArgumentException("unsupported warp survey version");
            }
            SurveyAheadStatus status = constant(SurveyAheadStatus.values(), in.readUnsignedByte());
            Optional<WarpSurveyProjection.Toward> survey = Optional.empty();
            if (flag(in)) {
                CelestialKey lane = readKey(in);
                WarpSurveyProjection.Place from = readPlace(in);
                WarpSurveyProjection.Place toward = readPlace(in);
                boolean underway = flag(in);
                int count = in.readUnsignedByte();
                if (count > WarpSurveyProjection.MAX_INSTRUMENTS) {
                    throw new IllegalArgumentException("too many survey instruments");
                }
                List<WarpSurveyProjection.Progress> instruments = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    instruments.add(new WarpSurveyProjection.Progress(
                            constant(SurveyInstrument.values(), in.readUnsignedByte()),
                            constant(ComponentGrade.values(), in.readUnsignedByte()), in.readUnsignedShort(),
                            flag(in)));
                }
                survey = Optional.of(new WarpSurveyProjection.Toward(lane, from, toward, underway, instruments));
            }
            int count = in.readUnsignedByte();
            if (count > WarpSurveyProjection.MAX_FINDS) {
                throw new IllegalArgumentException("too many survey finds");
            }
            List<WarpSurveyProjection.Find> finds = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                finds.add(new WarpSurveyProjection.Find(readPlace(in),
                        constant(ChartLevel.values(), in.readUnsignedByte()),
                        constant(SurveyInstrument.values(), in.readUnsignedByte()),
                        constant(ComponentGrade.values(), in.readUnsignedByte()), in.readLong(), flag(in)));
            }
            int omitted = in.readInt();
            long asOf = in.readLong();
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing warp survey bytes");
            }
            return new WarpSurveyProjection(survey, finds, omitted, asOf, status);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated warp survey picture", truncated);
        }
    }

    private static void writeKey(DataOutputStream out, CelestialKey key) throws IOException {
        if (!key.isReplicable()) {
            throw new IllegalArgumentException("not a replicable key: " + key);
        }
        out.writeUTF(key.namespace());
        out.writeUTF(key.path());
    }

    private static void writePlace(DataOutputStream out, WarpSurveyProjection.Place place) throws IOException {
        writeKey(out, place.key());
        out.writeUTF(place.name());
    }

    private static CelestialKey readKey(DataInputStream in) throws IOException {
        CelestialKey key = new CelestialKey(in.readUTF(), in.readUTF());
        if (!key.isReplicable()) {
            throw new IllegalArgumentException("not a replicable key");
        }
        return key;
    }

    private static WarpSurveyProjection.Place readPlace(DataInputStream in) throws IOException {
        return new WarpSurveyProjection.Place(readKey(in), in.readUTF());
    }

    private static boolean flag(DataInputStream in) throws IOException {
        int value = in.readUnsignedByte();
        if (value > 1) {
            throw new IllegalArgumentException("invalid warp survey flag");
        }
        return value == 1;
    }

    private static <T> T constant(T[] values, int code) {
        if (code >= values.length) {
            throw new IllegalArgumentException("unknown warp survey code " + code);
        }
        return values[code];
    }
}

package dev.voidcraft.persistence.survey;

import dev.voidcraft.domain.survey.SpaceSurveyLog;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.survey.SurveyEntry;
import dev.voidcraft.model.survey.SurveyFact;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.model.survey.SurveyReading;
import dev.voidcraft.model.survey.SurveyState;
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
 * The bytes of {@code <world>/voidcraft/navigation/space-survey.dat} (plan 8.2, ADR-0184 D1): every ship's survey
 * log, beside her charts.
 *
 * <p>A magic number, then the schema, then the rows. Every enum is written by its constant's <em>name</em>, so a
 * constant added later never changes what a saved file means, and a name this build does not know refuses the file.
 * Every count and string is bounded before it is allocated.
 */
public final class SpaceSurveySaveCodec {

    /** The file's magic: {@code VCSL}. */
    public static final int MAGIC = 0x5643534c;
    /** The schema this build writes, and the newest it reads. */
    public static final int SCHEMA = 1;
    /** The largest file this build reads. */
    public static final int MAX_BYTES = 64 * 1024 * 1024;
    /** The most rows a file may hold. */
    public static final int MAX_ROWS = 1_048_576;
    private static final int MAX_TEXT = 256;

    /** A file written by a newer build: never read, never overwritten. */
    public static final class NewerSchemaException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        NewerSchemaException(int schema) {
            super("space-survey.dat is schema " + schema + "; this build reads up to " + SCHEMA);
        }
    }

    private SpaceSurveySaveCodec() {
    }

    /**
     * @param rows the log's snapshot
     * @return the file's bytes
     */
    public static byte[] encode(List<SpaceSurveyLog.Row> rows) {
        Objects.requireNonNull(rows, "rows");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeInt(SCHEMA);
            out.writeInt(rows.size());
            for (SpaceSurveyLog.Row row : rows) {
                SurveyEntry entry = row.entry();
                SurveyReading reading = entry.reading();
                out.writeLong(row.ship().value());
                out.writeUTF(reading.object().namespace());
                out.writeUTF(reading.object().path());
                out.writeUTF(reading.contentClass().name());
                out.writeUTF(reading.state().name());
                out.writeDouble(reading.position().x());
                out.writeDouble(reading.position().y());
                out.writeDouble(reading.position().z());
                out.writeDouble(reading.uncertaintyMetres());
                out.writeLong(reading.radiusMetres());
                out.writeUTF(reading.realized().name());
                out.writeUTF(reading.lifeSigns().name());
                out.writeInt(reading.anomalyStrengthMilli());
                out.writeBoolean(reading.anomalyEdgeExact());
                out.writeUTF(reading.instrument().name());
                out.writeUTF(reading.instrumentClass().name());
                out.writeLong(entry.firstTick());
                out.writeLong(entry.lastTick());
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /**
     * @param bytes a file's bytes
     * @return its rows
     * @throws NewerSchemaException when a newer build wrote it
     * @throws IllegalArgumentException when it cannot be read
     */
    public static List<SpaceSurveyLog.Row> decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("space-survey.dat is larger than " + MAX_BYTES + " bytes");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readInt() != MAGIC) {
                throw new IllegalArgumentException("not a space-survey.dat");
            }
            int schema = in.readInt();
            if (schema > SCHEMA) {
                throw new NewerSchemaException(schema);
            }
            if (schema < 1) {
                throw new IllegalArgumentException("schema " + schema + " is not one any build wrote");
            }
            int count = in.readInt();
            if (count < 0 || count > MAX_ROWS) {
                throw new IllegalArgumentException("row count " + count + " out of bounds");
            }
            List<SpaceSurveyLog.Row> rows = new ArrayList<>(Math.min(count, 4096));
            for (int i = 0; i < count; i++) {
                ShipKey ship = new ShipKey(in.readLong());
                CelestialKey object = new CelestialKey(text(in), text(in));
                ContentClass contentClass = ContentClass.valueOf(text(in));
                SurveyState state = SurveyState.valueOf(text(in));
                WorldPoint position = new WorldPoint(in.readDouble(), in.readDouble(), in.readDouble());
                double uncertainty = in.readDouble();
                long radius = in.readLong();
                SurveyFact realized = SurveyFact.valueOf(text(in));
                SurveyFact life = SurveyFact.valueOf(text(in));
                int strength = in.readInt();
                boolean edge = in.readBoolean();
                SurveyInstrument instrument = SurveyInstrument.valueOf(text(in));
                ComponentGrade grade = ComponentGrade.valueOf(text(in));
                long first = in.readLong();
                long last = in.readLong();
                rows.add(new SpaceSurveyLog.Row(ship, new SurveyEntry(new SurveyReading(object, contentClass, state,
                        position, uncertainty, radius, realized, life, strength, edge, instrument, grade), first,
                        last)));
            }
            if (in.read() != -1) {
                throw new IllegalArgumentException("trailing bytes after the last row");
            }
            return List.copyOf(rows);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("space-survey.dat is truncated", truncated);
        }
    }

    private static String text(DataInputStream in) throws IOException {
        String text = in.readUTF();
        if (text.length() > MAX_TEXT) {
            throw new IllegalArgumentException("a name longer than " + MAX_TEXT + " characters");
        }
        return text;
    }
}

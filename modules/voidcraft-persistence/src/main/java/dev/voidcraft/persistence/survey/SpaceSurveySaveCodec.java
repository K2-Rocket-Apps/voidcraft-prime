package dev.voidcraft.persistence.survey;

import dev.voidcraft.domain.survey.SpaceSurveyLog;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.survey.ChartFind;
import dev.voidcraft.model.survey.SurveyEntry;
import dev.voidcraft.model.survey.SurveyFact;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.model.survey.SurveyReading;
import dev.voidcraft.model.survey.SurveyState;
import dev.voidcraft.model.survey.WarpSurvey;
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
 * <p>A magic number, then the schema, then the rows; from schema 2 (master plan R10) her chart finds made ahead of
 * her in warp and her survey ahead follow, each counted. Schema 1 is still read, as no finds and no survey. Every
 * enum is written by its constant's <em>name</em>, so a constant added later never changes what a saved file means,
 * and a name this build does not know refuses the file.
 * Every count and string is bounded before it is allocated.
 */
public final class SpaceSurveySaveCodec {

    /** The file's magic: {@code VCSL}. */
    public static final int MAGIC = 0x5643534c;
    /** The schema this build writes, and the newest it reads. */
    public static final int SCHEMA = 2;
    /** The largest file this build reads. */
    public static final int MAX_BYTES = 64 * 1024 * 1024;
    /** The most rows a file may hold. */
    public static final int MAX_ROWS = 1_048_576;
    /** The most chart finds a file may hold. */
    public static final int MAX_FINDS = 262_144;
    /** The most surveys ahead a file may hold. */
    public static final int MAX_SURVEYS = 65_536;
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
     * Everything one file holds.
     *
     * @param rows the survey log's rows
     * @param finds her chart finds, in the order made
     * @param surveys her surveys ahead
     */
    public record Saved(List<SpaceSurveyLog.Row> rows, List<SpaceSurveyLog.FindRow> finds,
            List<SpaceSurveyLog.SurveyRow> surveys) {
        public Saved {
            rows = List.copyOf(rows);
            finds = List.copyOf(finds);
            surveys = List.copyOf(surveys);
        }

        /**
         * @param log a log
         * @return all it holds
         */
        public static Saved of(SpaceSurveyLog log) {
            return new Saved(log.snapshot(), log.findSnapshot(), log.surveySnapshot());
        }
    }

    /**
     * @param rows the log's snapshot
     * @return the file's bytes, with no finds and no survey ahead
     */
    public static byte[] encode(List<SpaceSurveyLog.Row> rows) {
        Objects.requireNonNull(rows, "rows");
        return encode(new Saved(rows, List.of(), List.of()));
    }

    /**
     * @param saved all a log holds
     * @return the file's bytes
     */
    public static byte[] encode(Saved saved) {
        Objects.requireNonNull(saved, "saved");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeInt(SCHEMA);
            out.writeInt(saved.rows().size());
            for (SpaceSurveyLog.Row row : saved.rows()) {
                SurveyEntry entry = row.entry();
                SurveyReading reading = entry.reading();
                out.writeLong(row.ship().value());
                key(out, reading.object());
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
            out.writeInt(saved.finds().size());
            for (SpaceSurveyLog.FindRow row : saved.finds()) {
                ChartFind find = row.find();
                out.writeLong(row.ship().value());
                key(out, find.destination());
                out.writeUTF(find.level().name());
                out.writeUTF(find.instrument().name());
                out.writeUTF(find.instrumentClass().name());
                out.writeLong(find.tick());
                key(out, find.lane());
                key(out, find.toward());
            }
            out.writeInt(saved.surveys().size());
            for (SpaceSurveyLog.SurveyRow row : saved.surveys()) {
                WarpSurvey survey = row.survey();
                out.writeLong(row.ship().value());
                key(out, survey.lane());
                key(out, survey.toward());
                out.writeLong(survey.startedTick());
                out.writeInt(survey.lastReachedPermille());
                out.writeByte(survey.tracks().size());
                for (WarpSurvey.Track track : survey.tracks()) {
                    out.writeUTF(track.instrument().name());
                    out.writeUTF(track.grade().name());
                    out.writeInt(track.travelledPermille());
                }
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /**
     * Reads a file strictly: anything malformed, out of bounds or trailing throws.
     *
     * @param bytes the file's bytes
     * @return its rows
     * @throws NewerSchemaException for a newer build's file
     * @throws IllegalArgumentException for any other file it cannot read
     */
    public static List<SpaceSurveyLog.Row> decode(byte[] bytes) {
        return decodeSaved(bytes).rows();
    }

    /**
     * Reads a file strictly: anything malformed, out of bounds or trailing throws.
     *
     * @param bytes the file's bytes
     * @return all it holds; a schema 1 file holds no finds and no survey ahead
     * @throws NewerSchemaException for a newer build's file
     * @throws IllegalArgumentException for any other file it cannot read
     */
    public static Saved decodeSaved(byte[] bytes) {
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
            int count = count(in, MAX_ROWS, "row");
            List<SpaceSurveyLog.Row> rows = new ArrayList<>(Math.min(count, 4096));
            for (int i = 0; i < count; i++) {
                ShipKey ship = new ShipKey(in.readLong());
                CelestialKey object = key(in);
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
            List<SpaceSurveyLog.FindRow> finds = new ArrayList<>();
            List<SpaceSurveyLog.SurveyRow> surveys = new ArrayList<>();
            if (schema >= 2) {
                int findCount = count(in, MAX_FINDS, "find");
                for (int i = 0; i < findCount; i++) {
                    ShipKey ship = new ShipKey(in.readLong());
                    CelestialKey destination = key(in);
                    ChartLevel level = ChartLevel.valueOf(text(in));
                    SurveyInstrument instrument = SurveyInstrument.valueOf(text(in));
                    ComponentGrade grade = ComponentGrade.valueOf(text(in));
                    long tick = in.readLong();
                    finds.add(new SpaceSurveyLog.FindRow(ship, new ChartFind(destination, level, instrument, grade,
                            tick, key(in), key(in))));
                }
                int surveyCount = count(in, MAX_SURVEYS, "survey");
                for (int i = 0; i < surveyCount; i++) {
                    ShipKey ship = new ShipKey(in.readLong());
                    CelestialKey lane = key(in);
                    CelestialKey toward = key(in);
                    long started = in.readLong();
                    int reached = in.readInt();
                    int trackCount = in.readUnsignedByte();
                    if (trackCount > WarpSurvey.MAX_TRACKS) {
                        throw new IllegalArgumentException("a survey of " + trackCount + " tracks");
                    }
                    List<WarpSurvey.Track> tracks = new ArrayList<>(trackCount);
                    for (int t = 0; t < trackCount; t++) {
                        tracks.add(new WarpSurvey.Track(SurveyInstrument.valueOf(text(in)),
                                ComponentGrade.valueOf(text(in)), in.readInt()));
                    }
                    surveys.add(new SpaceSurveyLog.SurveyRow(ship, new WarpSurvey(lane, toward, started, reached,
                            tracks)));
                }
            }
            if (in.read() != -1) {
                throw new IllegalArgumentException("trailing bytes after the last row");
            }
            return new Saved(rows, finds, surveys);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("space-survey.dat is truncated", truncated);
        }
    }

    private static int count(DataInputStream in, int most, String what) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > most) {
            throw new IllegalArgumentException(what + " count " + count + " out of bounds");
        }
        return count;
    }

    private static void key(DataOutputStream out, CelestialKey key) throws IOException {
        out.writeUTF(key.namespace());
        out.writeUTF(key.path());
    }

    private static CelestialKey key(DataInputStream in) throws IOException {
        return new CelestialKey(text(in), text(in));
    }

    private static String text(DataInputStream in) throws IOException {
        String text = in.readUTF();
        if (text.length() > MAX_TEXT) {
            throw new IllegalArgumentException("a name longer than " + MAX_TEXT + " characters");
        }
        return text;
    }
}

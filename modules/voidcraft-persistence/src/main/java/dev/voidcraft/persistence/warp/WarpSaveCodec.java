package dev.voidcraft.persistence.warp;

import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.WarpJournal;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Kind;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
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
import java.util.UUID;

/**
 * The bytes of {@code <world>/voidcraft/warp/warp.dat} (Issue #43, ADR-0171 D5): every ship's drive record, her move
 * journal, and the crew records that put a player back aboard a ship that warped while they were away.
 *
 * <p>A magic number, then the schema. Every enum is written by its constant's <em>name</em>, never its ordinal, so a
 * constant added later never changes what a saved file means; a name this build does not know makes the file
 * unreadable rather than silently meaning something else. Every count is bounded before it is allocated.
 */
public final class WarpSaveCodec {

    /** The file's magic: {@code VCWP}. */
    public static final int MAGIC = 0x56435750;
    /**
     * The schema this build writes, and the newest it reads. Schema 2 (ADR-0171 Amendment 5) appends each record's
     * emergency override; a schema 1 file is read as every warp ordinary, which is what it was. Schema 3 appends the
     * way her crew chose to go to warp; older files are read as a normal warp. Schema 4 (ADR-0185) appends the factor
     * her crew chose (a byte, 0 for her top) and the class of the core the attempt was armed with (its
     * {@link ComponentGrade#wireCode()}, or {@value #NO_CORE} for none); older files are read at her top factor
     * with no core, so a transit saved before cores existed is never dropped for one. Schema 5 (ADR-0187) appends the
     * bubble a guest rides to each record, and the bubble a join puts her in to each journal entry, each a flag and,
     * when set, the host, his warp's number, the side by name, the rank and the place; older files are read as no ship
     * a guest and no join in hand.
     */
    public static final int SCHEMA = 5;
    /** The byte schema 4 writes for an attempt armed with no core. */
    public static final int NO_CORE = 255;
    /** The largest file this build reads. */
    public static final int MAX_BYTES = 8 * 1024 * 1024;
    /** The most ship entries a file holds. */
    public static final int MAX_SHIPS = 4_096;
    /** The most crew records a file holds. */
    public static final int MAX_CREW = 16_384;

    private static final int MAX_TEXT = 256;

    /**
     * What a file held.
     *
     * @param clock the warp clock: ticks the drive has run, across restarts (the server's tick count starts again at
     *     zero each boot, and a transit's progress is measured on this)
     * @param ships every ship's drive and journal
     * @param crew every crew record
     */
    public record Saved(long clock, List<ShipEntry> ships, List<WarpJournal.CrewRecord> crew) {
        public Saved {
            if (clock < 0) {
                throw new IllegalArgumentException("the warp clock is non-negative");
            }
            ships = List.copyOf(Objects.requireNonNull(ships, "ships"));
            crew = List.copyOf(Objects.requireNonNull(crew, "crew"));
            if (ships.size() > MAX_SHIPS || crew.size() > MAX_CREW) {
                throw new IllegalArgumentException("warp save over its bounds");
            }
        }
    }

    /**
     * One ship's saved drive.
     *
     * @param record her drive
     * @param journal her move journal
     */
    public record ShipEntry(WarpRecord record, WarpJournal journal) {
        public ShipEntry {
            Objects.requireNonNull(record, "record");
            Objects.requireNonNull(journal, "journal");
            if (!record.ship().equals(journal.ship())) {
                throw new IllegalArgumentException("a ship entry's record and journal name one ship");
            }
        }
    }

    /** A file written by a newer build: never read, never overwritten. */
    public static final class NewerSchemaException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        NewerSchemaException(int schema) {
            super("warp.dat is schema " + schema + "; this build reads up to " + SCHEMA);
        }
    }

    private WarpSaveCodec() {
    }

    /**
     * @param saved what to save
     * @return the file's bytes
     * @throws IllegalArgumentException when the encoding would exceed {@link #MAX_BYTES}
     */
    public static byte[] encode(Saved saved) {
        Objects.requireNonNull(saved, "saved");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeInt(SCHEMA);
            out.writeLong(saved.clock());
            out.writeInt(saved.ships().size());
            for (ShipEntry entry : saved.ships()) {
                writeRecord(out, entry.record());
                writeJournal(out, entry.journal());
            }
            out.writeInt(saved.crew().size());
            for (WarpJournal.CrewRecord crew : saved.crew()) {
                out.writeLong(crew.player().getMostSignificantBits());
                out.writeLong(crew.player().getLeastSignificantBits());
                out.writeLong(crew.ship().value());
                out.writeDouble(crew.localX());
                out.writeDouble(crew.localY());
                out.writeDouble(crew.localZ());
                out.writeLong(crew.moveGeneration());
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        if (bytes.size() > MAX_BYTES) {
            throw new IllegalArgumentException("warp.dat would be " + bytes.size() + " bytes, over " + MAX_BYTES);
        }
        return bytes.toByteArray();
    }

    /**
     * @param bytes a file's bytes
     * @return what it held
     * @throws NewerSchemaException when a newer build wrote it
     * @throws IllegalArgumentException when it is not a readable warp file
     */
    public static Saved decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("warp.dat is larger than " + MAX_BYTES + " bytes");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readInt() != MAGIC) {
                throw new IllegalArgumentException("warp.dat has the wrong magic");
            }
            int schema = in.readInt();
            if (schema > SCHEMA) {
                throw new NewerSchemaException(schema);
            }
            if (schema < 1) {
                throw new IllegalArgumentException("warp.dat has schema " + schema);
            }
            long clock = in.readLong();
            if (clock < 0) {
                throw new IllegalArgumentException("warp.dat has a negative clock");
            }
            int ships = bounded(in.readInt(), MAX_SHIPS, "ships");
            List<ShipEntry> entries = new ArrayList<>(ships);
            for (int i = 0; i < ships; i++) {
                WarpRecord record = readRecord(in, schema);
                entries.add(new ShipEntry(record, readJournal(in, record.ship(), schema)));
            }
            int crewCount = bounded(in.readInt(), MAX_CREW, "crew records");
            List<WarpJournal.CrewRecord> crew = new ArrayList<>(crewCount);
            for (int i = 0; i < crewCount; i++) {
                UUID player = new UUID(in.readLong(), in.readLong());
                crew.add(new WarpJournal.CrewRecord(player, new ShipKey(in.readLong()), in.readDouble(),
                        in.readDouble(), in.readDouble(), in.readLong()));
            }
            if (in.available() != 0) {
                throw new IllegalArgumentException("warp.dat has " + in.available() + " trailing bytes");
            }
            return new Saved(clock, entries, crew);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("warp.dat is truncated", truncated);
        }
    }

    private static void writeRecord(DataOutputStream out, WarpRecord r) throws IOException {
        out.writeLong(r.ship().value());
        out.writeUTF(r.state().name());
        out.writeLong(r.request());
        out.writeLong(r.sinceTick());
        writeLeg(out, r.leg());
        out.writeLong(r.chargeWattTicks());
        out.writeLong(r.servedWattTicks());
        out.writeLong(r.spentWattTicks());
        out.writeLong(r.heatMicro());
        out.writeBoolean(r.confirmed());
        out.writeLong(r.transitStartTick());
        out.writeLong(r.transitTicks());
        out.writeInt(r.reachedPermille());
        out.writeUTF(r.dropCause().name());
        out.writeUTF(r.refusal().name());
        out.writeInt(r.lowPowerTicks());
        writeLeg(out, r.interrupted());
        out.writeBoolean(r.emergency());
        out.writeUTF(r.kind().name());
        out.writeByte(r.factor());
        out.writeByte(r.coreAtArm().map(ComponentGrade::wireCode).orElse(NO_CORE));
        writeBubble(out, r.bubble());
    }

    private static WarpRecord readRecord(DataInputStream in, int schema) throws IOException {
        ShipKey ship = new ShipKey(in.readLong());
        State state = State.valueOf(text(in));
        long request = in.readLong();
        long since = in.readLong();
        Optional<WarpLeg> leg = readLeg(in);
        long charge = in.readLong();
        long served = in.readLong();
        long spent = in.readLong();
        long heat = in.readLong();
        boolean confirmed = in.readBoolean();
        long transitStart = in.readLong();
        long transitTicks = in.readLong();
        int reached = in.readInt();
        DropCause cause = DropCause.valueOf(text(in));
        Refusal refusal = Refusal.valueOf(text(in));
        int lowPower = in.readInt();
        Optional<WarpLeg> interrupted = readLeg(in);
        boolean emergency = schema >= 2 && in.readBoolean();
        Kind kind = schema >= 3 ? Kind.valueOf(text(in)) : Kind.NORMAL;
        int factor = schema >= 4 ? in.readUnsignedByte() : 0;
        Optional<ComponentGrade> core = Optional.empty();
        if (schema >= 4) {
            int code = in.readUnsignedByte();
            if (code != NO_CORE) {
                core = Optional.of(ComponentGrade.fromWireCode(code)
                        .orElseThrow(() -> new IllegalArgumentException("warp.dat names core class " + code)));
            }
        }
        Optional<WarpRecord.Bubble> bubble = schema >= 5 ? readBubble(in) : Optional.empty();
        return new WarpRecord(ship, state, request, since, leg, charge, served, spent, heat, confirmed, transitStart,
                transitTicks, reached, cause, refusal, lowPower, interrupted, emergency, kind, factor, core, bubble);
    }

    private static void writeBubble(DataOutputStream out, Optional<WarpRecord.Bubble> bubble) throws IOException {
        out.writeBoolean(bubble.isPresent());
        if (bubble.isEmpty()) {
            return;
        }
        WarpRecord.Bubble b = bubble.get();
        out.writeLong(b.host().value());
        out.writeLong(b.hostRequest());
        out.writeUTF(b.side().name());
        out.writeInt(b.rank());
        out.writeDouble(b.right());
        out.writeDouble(b.up());
        out.writeDouble(b.back());
    }

    private static Optional<WarpRecord.Bubble> readBubble(DataInputStream in) throws IOException {
        if (!in.readBoolean()) {
            return Optional.empty();
        }
        return Optional.of(new WarpRecord.Bubble(new ShipKey(in.readLong()), in.readLong(),
                BubbleSlots.Side.valueOf(text(in)), in.readInt(), in.readDouble(), in.readDouble(), in.readDouble()));
    }

    private static void writeLeg(DataOutputStream out, Optional<WarpLeg> leg) throws IOException {
        out.writeBoolean(leg.isPresent());
        if (leg.isEmpty()) {
            return;
        }
        WarpLeg l = leg.orElseThrow();
        writeKey(out, l.lane());
        writeKey(out, l.from());
        writeKey(out, l.to());
        out.writeLong(l.routeDigest());
        out.writeDouble(l.distanceMetres());
        out.writeInt(l.startPermille());
        out.writeUTF(l.fromName());
        out.writeUTF(l.toName());
    }

    private static Optional<WarpLeg> readLeg(DataInputStream in) throws IOException {
        if (!in.readBoolean()) {
            return Optional.empty();
        }
        return Optional.of(new WarpLeg(readKey(in), readKey(in), readKey(in), in.readLong(), in.readDouble(),
                in.readInt(), text(in), text(in)));
    }

    private static void writeJournal(DataOutputStream out, WarpJournal journal) throws IOException {
        out.writeLong(journal.request());
        out.writeUTF(journal.stage().name());
        out.writeInt(journal.slot());
        out.writeBoolean(journal.target().isPresent());
        if (journal.target().isPresent()) {
            WorldPoint p = journal.target().orElseThrow();
            out.writeDouble(p.x());
            out.writeDouble(p.y());
            out.writeDouble(p.z());
        }
        out.writeLong(journal.moveGeneration());
        writeBubble(out, journal.joining());
    }

    private static WarpJournal readJournal(DataInputStream in, ShipKey ship, int schema) throws IOException {
        long request = in.readLong();
        WarpJournal.Stage stage = WarpJournal.Stage.valueOf(text(in));
        int slot = in.readInt();
        Optional<WorldPoint> target = in.readBoolean()
                ? Optional.of(new WorldPoint(in.readDouble(), in.readDouble(), in.readDouble())) : Optional.empty();
        long generation = in.readLong();
        Optional<WarpRecord.Bubble> joining = schema >= 5 ? readBubble(in) : Optional.empty();
        return new WarpJournal(ship, request, stage, slot, target, generation, joining);
    }

    private static void writeKey(DataOutputStream out, CelestialKey key) throws IOException {
        out.writeUTF(key.namespace());
        out.writeUTF(key.path());
    }

    private static CelestialKey readKey(DataInputStream in) throws IOException {
        return new CelestialKey(text(in), text(in));
    }

    private static String text(DataInputStream in) throws IOException {
        String text = in.readUTF();
        if (text.length() > MAX_TEXT) {
            throw new IllegalArgumentException("warp.dat holds an over-long name");
        }
        return text;
    }

    private static int bounded(int count, int max, String what) {
        if (count < 0 || count > max) {
            throw new IllegalArgumentException("warp.dat has " + count + " " + what + ", over " + max);
        }
        return count;
    }
}

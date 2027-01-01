package dev.voidcraft.persistence.planet;

import dev.voidcraft.model.hull.HullPose;
import dev.voidcraft.model.hull.RegionId;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.SectorIndex;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

/** Schema two. A single durable journal can name several independent moves in flight. */
public final class MoveJournal {

    private static final java.util.regex.Pattern DEVICE = java.util.regex.Pattern.compile(
            "(?i)(?:CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|(?:COM|LPT)[1-9\u00b9\u00b2\u00b3])");

    private static boolean invalidPart(String part) {
        if (part.isBlank() || part.endsWith(" ") || part.endsWith(".")
                || part.chars().anyMatch(c -> c < 32 || "<>:\"\\|?*".indexOf(c) >= 0)) {
            return true;
        }
        int dot = part.indexOf('.');
        String base = dot < 0 ? part : part.substring(0, dot);
        return DEVICE.matcher(base.stripTrailing()).matches();
    }

    private static final int SCHEMA = 2;

    public enum Stage {
        INTENT,
        ALL_SAFE,
        DONE
    }

    public record Chunk(RegionId region, int x, int z) {
        public Chunk {
            Objects.requireNonNull(region);
        }
    }

    public record Move(long number, Stage stage, Map<ShipId, HullPose> ships, Map<UUID, HullPose> people,
            List<Chunk> chunks, Map<String, String> files) {
        public Move {
            Objects.requireNonNull(stage);
            ships = Map.copyOf(ships);
            people = Map.copyOf(people);
            chunks = List.copyOf(chunks);
            files = Map.copyOf(files);
            if (number < 1 || ships.isEmpty() || (stage == Stage.INTENT) != files.isEmpty()
                    || new HashSet<>(chunks).size() != chunks.size()) {
                throw new IllegalArgumentException("invalid move manifest");
            }
            // A manifest has to identify the same distinct files on every supported host.
            var paths = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            files.forEach((name, hash) -> {
                if (!hash.matches("[a-f0-9]{64}") || !paths.add(name)) {
                    throw new IllegalArgumentException("invalid or repeated move file");
                }
                for (String part : name.split("/", -1)) {
                    if (invalidPart(part)) {
                        throw new IllegalArgumentException("invalid move path");
                    }
                }
            });
        }
    }

    private MoveJournal() {
    }

    static Bytes empty(EngineWorld.Identity identity) {
        return encode(identity, List.of());
    }

    static void requireEmpty(Bytes file, EngineWorld.Identity identity) throws IOException {
        if (!decode(file, identity).isEmpty()) {
            throw new IOException("Transfer recovery is required");
        }
    }

    public static Bytes encode(EngineWorld.Identity identity, List<Move> moves) {
        return PlanetJournalCodec.frame(PlanetJournalCodec.MAGIC, SCHEMA, PlanetJournalCodec.write(out -> {
            PlanetJournalCodec.string(out, identity.world());
            out.writeInt(identity.block());
            out.writeInt(moves.size());
            var active = new Participants();
            for (Move move : moves) {
                active.add(move);
                write(out, move);
                if (out.size() > PlanetJournalCodec.MAX_FILE_BYTES - PlanetJournalCodec.HEADER_BYTES) {
                    throw new IllegalArgumentException("move journal exceeds the file limit");
                }
            }
        }));
    }

    public static List<Move> decode(Bytes file, EngineWorld.Identity identity) throws IOException {
        var payload = PlanetJournalCodec.unframe(PlanetJournalCodec.MAGIC, SCHEMA, file,
                PlanetJournalCodec.MAX_FILE_BYTES);
        try (var in = PlanetJournalCodec.input(payload)) {
            if (!identity.world().equals(PlanetJournalCodec.string(in)) || identity.block() != in.readInt()) {
                throw new IOException("Transfer journal belongs to another world");
            }
            List<Move> moves = new ArrayList<>();
            var active = new Participants();
            for (int left = count(in); left > 0; left--) {
                Move move = read(in);
                active.add(move);
                moves.add(move);
            }
            PlanetJournalCodec.end(in);
            return List.copyOf(moves);
        }
    }

    /** An unfinished transfer owns each of its ships and people until its completion is durable. */
    private static final class Participants {
        private final HashSet<Long> numbers = new HashSet<>();
        private final HashSet<ShipId> ships = new HashSet<>();
        private final HashSet<UUID> people = new HashSet<>();

        void add(Move move) {
            if (!numbers.add(move.number())) {
                throw new IllegalArgumentException("duplicate move number");
            }
            if (move.stage() != Stage.DONE && (move.ships().keySet().stream().anyMatch(id -> !ships.add(id))
                    || move.people().keySet().stream().anyMatch(id -> !people.add(id)))) {
                throw new IllegalArgumentException("a ship or person is in two active moves");
            }
        }
    }

    private static void write(DataOutputStream out, Move move) throws IOException {
        out.writeLong(move.number());
        out.writeByte(move.stage().ordinal());
        out.writeInt(move.ships().size());
        for (var entry : new TreeMap<>(move.ships()).entrySet()) {
            out.writeLong(entry.getKey().high());
            out.writeLong(entry.getKey().low());
            pose(out, entry.getValue());
        }
        out.writeInt(move.people().size());
        for (var entry : new TreeMap<>(move.people()).entrySet()) {
            out.writeLong(entry.getKey().getMostSignificantBits());
            out.writeLong(entry.getKey().getLeastSignificantBits());
            pose(out, entry.getValue());
        }
        out.writeInt(move.chunks().size());
        for (Chunk chunk : move.chunks()) {
            region(out, chunk.region());
            out.writeInt(chunk.x());
            out.writeInt(chunk.z());
        }
        out.writeInt(move.files().size());
        for (var entry : new TreeMap<>(move.files()).entrySet()) {
            PlanetJournalCodec.string(out, entry.getKey());
            PlanetJournalCodec.string(out, entry.getValue());
        }
    }

    private static Move read(DataInputStream in) throws IOException {
        long number = in.readLong();
        int stage = in.readUnsignedByte();
        if (stage >= Stage.values().length) {
            throw new IllegalArgumentException("unknown move stage");
        }
        Map<ShipId, HullPose> ships = new HashMap<>();
        for (int left = count(in); left > 0; left--) {
            put(ships, new ShipId(in.readLong(), in.readLong()), pose(in));
        }
        Map<UUID, HullPose> people = new HashMap<>();
        for (int left = count(in); left > 0; left--) {
            put(people, new UUID(in.readLong(), in.readLong()), pose(in));
        }
        List<Chunk> chunks = new ArrayList<>();
        for (int left = count(in); left > 0; left--) {
            chunks.add(new Chunk(region(in), in.readInt(), in.readInt()));
        }
        Map<String, String> files = new HashMap<>();
        for (int left = count(in); left > 0; left--) {
            put(files, PlanetJournalCodec.string(in), PlanetJournalCodec.string(in));
        }
        return new Move(number, Stage.values()[stage], ships, people, chunks, files);
    }

    private static int count(DataInputStream in) throws IOException {
        return PlanetJournalCodec.count(in, PlanetJournalCodec.MAX_FILE_BYTES);
    }

    private static <K, V> void put(Map<K, V> map, K key, V value) {
        if (map.putIfAbsent(key, value) != null) {
            throw new IllegalArgumentException("duplicate move entry");
        }
    }

    private static void pose(DataOutputStream out, HullPose value) throws IOException {
        region(out, value.region());
        for (double part : new double[] {value.px(), value.py(), value.pz(), value.qx(), value.qy(), value.qz(),
                value.qw(), value.vx(), value.vy(), value.vz(), value.wx(), value.wy(), value.wz()}) {
            out.writeDouble(part);
        }
    }

    private static HullPose pose(DataInputStream in) throws IOException {
        return new HullPose(region(in), in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(),
                in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(),
                in.readDouble(), in.readDouble(), in.readDouble());
    }

    private static void region(DataOutputStream out, RegionId id) throws IOException {
        PlanetJournalCodec.string(out, id.universe());
        PlanetJournalCodec.string(out, id.realm());
        PlanetJournalCodec.string(out, id.system());
        out.writeInt(id.sector().x());
        out.writeInt(id.sector().y());
        out.writeInt(id.sector().z());
        PlanetJournalCodec.string(out, id.world().namespace());
        PlanetJournalCodec.string(out, id.world().path());
    }

    private static RegionId region(DataInputStream in) throws IOException {
        return new RegionId(PlanetJournalCodec.string(in), PlanetJournalCodec.string(in), PlanetJournalCodec.string(in),
                new SectorIndex(in.readInt(), in.readInt(), in.readInt()),
                new DimensionKey(PlanetJournalCodec.string(in), PlanetJournalCodec.string(in)));
    }
}

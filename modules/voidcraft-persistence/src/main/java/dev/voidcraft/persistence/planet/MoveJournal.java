package dev.voidcraft.persistence.planet;

import dev.voidcraft.model.hull.HullPose;
import dev.voidcraft.model.hull.RegionId;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Schema two. A single durable journal can name several independent moves in flight. */
public final class MoveJournal {

    private static final int SCHEMA = 2;

    public enum Stage {
        INTENT,
        ALL_SAFE,
        DONE
    }

    public record Chunk(RegionId region, int x, int z) {
    }

    public record Move(long number, Stage stage, Map<ShipId, HullPose> ships, Map<UUID, HullPose> people,
            List<Chunk> chunks, Map<String, String> files) {
    }

    private MoveJournal() {
    }

    public static Bytes encode(EngineWorld.Identity identity, List<Move> moves) {
        return empty(identity);
    }

    public static List<Move> decode(Bytes file, EngineWorld.Identity identity) throws IOException {
        requireEmpty(file, identity);
        return List.of();
    }

    static Bytes empty(EngineWorld.Identity identity) {
        return PlanetJournalCodec.frame(PlanetJournalCodec.MAGIC, SCHEMA, PlanetJournalCodec.write(out -> {
            PlanetJournalCodec.string(out, identity.world());
            out.writeInt(identity.block());
            out.writeInt(0);
        }));
    }

    static void requireEmpty(Bytes file, EngineWorld.Identity identity) throws IOException {
        var payload = PlanetJournalCodec.unframe(PlanetJournalCodec.MAGIC, SCHEMA, file,
                PlanetJournalCodec.MAX_FILE_BYTES);
        try (var in = PlanetJournalCodec.input(payload)) {
            if (!identity.world().equals(PlanetJournalCodec.string(in)) || identity.block() != in.readInt()) {
                throw new IOException("Transfer journal belongs to another world");
            }
            if (in.readInt() != 0) {
                throw new IOException("Transfer recovery is required");
            }
            PlanetJournalCodec.end(in);
        }
    }
}

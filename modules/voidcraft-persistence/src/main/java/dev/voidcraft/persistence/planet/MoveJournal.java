package dev.voidcraft.persistence.planet;

import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import java.io.IOException;

/** Schema two. The flight prototype starts only with an empty transfer journal. */
final class MoveJournal {

    private static final int SCHEMA = 2;

    private MoveJournal() {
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

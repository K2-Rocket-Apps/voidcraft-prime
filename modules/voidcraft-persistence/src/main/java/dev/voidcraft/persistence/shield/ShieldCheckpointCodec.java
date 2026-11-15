package dev.voidcraft.persistence.shield;

import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/** Retains the existing shield schema, including all six regions and the crew's colour choice. */
public final class ShieldCheckpointCodec {
    /** Largest legal version-5 frame: fixed fields plus six bounded emitter lists. Older schemas are smaller. */
    public static final int MAX_BYTES = 524 + 6 * ShieldRegionState.MAX_EMITTERS * Long.BYTES;
    private final ShieldCodec codec = new ShieldCodec();

    /** The bank and each emitter list already own immutable data; encoding belongs on the storage worker. */
    public Checkpoint encode(ShieldBankSnapshot snapshot, long generation) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (snapshot.ship().reserved() || generation <= 0) {
            throw new IllegalArgumentException("invalid shield checkpoint identity or generation");
        }
        byte[] bytes = codec.encode(snapshot);
        if (bytes.length > MAX_BYTES) { throw new IllegalArgumentException("shield checkpoint exceeds its bound"); }
        return new Checkpoint("shields", generation, "shields/" + snapshot.ship().value(), new Bytes(bytes));
    }

    /** Validates both journal provenance and the owner encoded inside the checksummed payload. */
    public ShieldBankSnapshot decode(Checkpoint checkpoint, ShipKey ship) {
        Objects.requireNonNull(checkpoint, "checkpoint"); Objects.requireNonNull(ship, "ship");
        if (!checkpoint.participant().equals("shields") || checkpoint.generation() <= 0
                || !checkpoint.provenance().equals("shields/" + ship.value())) {
            throw new IllegalArgumentException("shield checkpoint belongs to another participant or generation");
        }
        if (checkpoint.payload().size() > MAX_BYTES) {
            throw new IllegalArgumentException("shield checkpoint exceeds its bound");
        }
        return decodeFile(checkpoint.payload().copy(), ship);
    }

    static ShieldBankSnapshot decodeFile(byte[] bytes, ShipKey ship) {
        Objects.requireNonNull(bytes, "bytes"); Objects.requireNonNull(ship, "ship");
        if (bytes.length > MAX_BYTES || ship.reserved()) {
            throw new IllegalArgumentException("invalid shield checkpoint size or owner");
        }
        // ShieldCodec bounds each emitter count before allocation and rejects trailing bytes and unknown schemas.
        ShieldBankSnapshot snapshot = new ShieldCodec().decode(bytes);
        if (!snapshot.ship().equals(ship)) {
            throw new IllegalArgumentException("shield participant file belongs to another ship");
        }
        return snapshot;
    }
}
